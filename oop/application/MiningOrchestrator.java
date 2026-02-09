package oop.application;

import oop.domain.model.*;
import oop.domain.engine.*;
import oop.domain.collection.TopKPatternCollector;
import oop.infrastructure.computation.*;
import oop.infrastructure.parallel.*;
import oop.application.MiningConfiguration.SearchStrategy;
import oop.application.MiningConfiguration.ParallelizationScope;

import java.io.PrintWriter;
import java.io.FileWriter;
import java.util.*;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.concurrent.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Orchestrates the three-phase PTK-HUIM mining workflow.
 *
 * <h3>Phase sequence</h3>
 * <ol>
 *   <li><b>PREPROCESSING</b> — compute PTWU and EP for all items via {@link PTWUCalculator},
 *       rank items by PTWU ascending, and build per-item {@link oop.domain.model.UtilityProbabilityList} entries.</li>
 *   <li><b>INITIALIZATION</b> — evaluate and admit qualifying 1-itemsets into the collector,
 *       then snapshot the current Top-K minimum EU as {@code initialMiningThreshold} to prevent TOCTOU races in Phase 3.</li>
 *   <li><b>MINING</b> — ForkJoin work-stealing across all prefix subtrees using the selected {@link oop.domain.engine.SearchEngine}.</li>
 * </ol>
 *
 * <p>Parallelization scope (Phase 1 preprocessing and/or Phase 3 mining) is controlled by
 * {@link MiningConfiguration.ParallelizationScope}.
 *
 * <p>All phases share state through a {@link MiningContext} instance that
 * is created fresh for each call to {@link #mine(ProfitTable, List)}.
 */
public final class MiningOrchestrator {

    private final MiningConfiguration config;
    private final PTWUCalculator ptwuCalculator;
    private final ForkJoinPool executorPool;

    /**
     * Constructs an orchestrator for the given configuration and profit table.
     *
     * <p>A {@link java.util.concurrent.ForkJoinPool} of the configured parallelism
     * is created immediately and reused across all parallel phases.
     *
     * @param config      immutable mining parameters
     * @param profitTable item profit lookup (used for PTWU and utility computation)
     */
    public MiningOrchestrator(MiningConfiguration config, ProfitTable profitTable) {
        this.config = config;
        this.ptwuCalculator = new PTWUCalculator(profitTable);
        this.executorPool = new ForkJoinPool(config.getParallelism());
    }

    /**
     * Executes the three-phase PTK-HUIM algorithm on the given database.
     *
     * @param profitTable profit table (same instance as passed to the constructor)
     * @param database    list of uncertain transactions to mine
     * @return top-k patterns ordered by Expected Utility descending
     */
    public List<HighUtilityPattern> mine(ProfitTable profitTable, List<Transaction> database) {
        MiningContext context = new MiningContext(config, profitTable, database);

        ParallelizationScope scope = config.getParallelizationScope();

        // PHASE 1: Preprocessing (PTWU/EP computation + Ranking + UPU-List construction)
        long t1 = System.currentTimeMillis();
        boolean prepParallel = (scope == ParallelizationScope.FULL_PARALLEL ||
                                scope == ParallelizationScope.PARALLEL_PREP);
        if (config.isDebugMode()) {
            System.err.printf("[Phase 1: PREPROCESSING] Computing PTWU, EP, ranking items, and building UPU-Lists (%s)...%n",
                prepParallel ? "parallel" : "sequential");
        }
        phase1_Preprocessing(context, prepParallel);
        long t2 = System.currentTimeMillis();
        if (config.isDebugMode()) {
            System.err.printf("[Phase 1] Time: %d ms%n", t2 - t1);
        }

        // PHASE 2: Initialization (Single-item evaluation + Threshold capture)
        if (config.isDebugMode()) {
            System.err.println("[Phase 2: INITIALIZATION] Evaluating 1-itemsets and capturing initial threshold...");
        }
        phase2_Initialization(context);
        long t3 = System.currentTimeMillis();
        if (config.isDebugMode()) {
            System.err.printf("[Phase 2] Time: %d ms%n", t3 - t2);
        }

        // PHASE 3: Mining (Parallel prefix-growth)
        boolean miningParallel = (scope == ParallelizationScope.FULL_PARALLEL ||
                                  scope == ParallelizationScope.PARALLEL_MINING);
        if (config.isDebugMode()) {
            System.err.printf("[Phase 3: MINING] Starting %s prefix-growth mining...%n",
                miningParallel ? "parallel" : "sequential");
        }
        phase3_Mining(context, miningParallel);
        long t4 = System.currentTimeMillis();
        if (config.isDebugMode()) {
            System.err.printf("[Phase 3] Time: %d ms%n", t4 - t3);
            System.err.printf("[TOTAL] Time: %d ms%n", t4 - t1);
        }

        return context.getCollector().getCollectedPatterns();
    }

    // =========================================================================
    // Phase 1: Preprocessing
    // =========================================================================

    /**
     * Phase 1: PREPROCESSING - Computes PTWU and EP for all items, ranks items by PTWU,
     * and builds UPU-Lists for all valid single items.
     *
     * @param context the mining context
     * @param parallel if true, uses parallel execution; otherwise sequential
     */
    private void phase1_Preprocessing(MiningContext context, boolean parallel) {
        // Step 1a: Compute PTWU and EP
        PTWUCalculator.Phase1Result phase1Result = parallel
            ? ptwuCalculator.computePhase1_Parallel(context.getDatabase(), executorPool)
            : ptwuCalculator.computePhase1_Sequential(context.getDatabase());

        // Step 1b: Filter valid items by EP threshold
        context.setItemPTWU(phase1Result.ptwu);
        context.setItemExistentialProbabilities(phase1Result.ep);

        Set<Integer> validItems = phase1Result.ep.entrySet().stream()
            .filter(e -> e.getValue() >= config.getMinProbability() - EPSILON)
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
        context.setValidItems(validItems);

        if (config.isDebugMode()) {
            System.err.printf("  Valid items after EP filter: %d / %d%n",
                validItems.size(), phase1Result.ep.size());
        }

        // Step 1c: Rank items by PTWU ascending
        ItemRanking ranking = ItemRanking.fromPTWUMap(
            context.getItemPTWU(), context.getValidItems());
        context.setItemRanking(ranking);

        // Step 1d: Build UPU-Lists for all valid single items
        Map<Integer, UtilityProbabilityList> singleItemLists = parallel
            ? buildSingleItemLists_Parallel(context)
            : buildSingleItemLists_Sequential(context);
        context.setSingleItemLists(singleItemLists);

        if (config.isDebugMode()) {
            System.err.printf("  UPU-Lists created: %d%n", singleItemLists.size());
        }
    }

    // =========================================================================
    // Phase 2: Initialization
    // =========================================================================

    /**
     * Phase 2: INITIALIZATION - Evaluates all 1-itemsets and captures the initial
     * Top-K threshold before parallel mining begins.
     *
     * @param context the mining context
     */
    private void phase2_Initialization(MiningContext context) {
        // Step 2a: Evaluate and collect 1-itemsets
        TopKPatternCollector collector = context.getCollector();
        for (int item : context.getItemRanking().getSortedItems()) {
            UtilityProbabilityList itemList = context.getSingleItemLists().get(item);
            if (itemList == null) continue;

            double eu = itemList.expectedUtility;
            double ep = itemList.existentialProbability;

            boolean epOk = !config.isEpPruningEnabled() || ep >= config.getMinProbability() - EPSILON;
            if (epOk && eu >= collector.admissionThreshold - EPSILON) {
                collector.tryCollect(itemList);
            }
        }

        // Step 2b: Capture initial threshold for mining phase
        context.getThresholdCoordinator().captureInitialThreshold();

        if (config.isDebugMode()) {
            System.err.printf("  Initial threshold captured: %.4f%n",
                context.getThresholdCoordinator().getInitialThreshold());
        }
    }

    // =========================================================================
    // Phase 3: Mining
    // =========================================================================

    /**
     * Phase 3: MINING - Explores all multi-item patterns via prefix-growth with pruning.
     *
     * @param context the mining context
     * @param parallel if true, uses parallel ForkJoin mining; otherwise sequential
     */
    private void phase3_Mining(MiningContext context, boolean parallel) {
        if (parallel) {
            phase3_Mining_Parallel(context);
        } else {
            phase3_Mining_Sequential(context);
        }
    }

    private Map<Integer, UtilityProbabilityList> buildSingleItemLists_Parallel(MiningContext context) {
        Map<Integer, List<UtilityProbabilityList.Entry>> itemEntries =
            collectItemEntries_Parallel(context);
        return buildListsFromEntries(itemEntries, context, true);
    }

    private Map<Integer, UtilityProbabilityList> buildSingleItemLists_Sequential(MiningContext context) {
        Map<Integer, List<UtilityProbabilityList.Entry>> itemEntries =
            collectItemEntries_Sequential(context);
        return buildListsFromEntries(itemEntries, context, false);
    }

    private Map<Integer, UtilityProbabilityList> buildListsFromEntries(
            Map<Integer, List<UtilityProbabilityList.Entry>> itemEntries,
            MiningContext context, boolean parallel) {
        ConcurrentHashMap<Integer, UtilityProbabilityList> lists = new ConcurrentHashMap<>();
        List<Integer> sortedItems = context.getItemRanking().getSortedItems();

        java.util.function.Consumer<Integer> buildOne = item -> {
            List<UtilityProbabilityList.Entry> entries = itemEntries.get(item);
            if (entries != null && !entries.isEmpty()) {
                Set<Integer> itemset = new HashSet<>();
                itemset.add(item);
                UtilityProbabilityList list = new UtilityProbabilityList.Builder()
                    .fromEntries(itemset, entries, context.getItemPTWU().getOrDefault(item, 0.0))
                    .build();
                boolean epOk = !config.isEpPruningEnabled() ||
                    list.getExistentialProbability() >= config.getMinProbability() - EPSILON;
                if (epOk) {
                    lists.put(item, list);
                }
            }
        };

        if (parallel) {
            // Force parallelStream to run inside the dedicated pool so that
            // --parallelism N controls Phase 2b thread count, not commonPool.
            try {
                executorPool.submit(
                    (Runnable) () -> sortedItems.parallelStream().forEach(buildOne)
                ).get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Phase 2 UPU-List construction interrupted", e);
            } catch (ExecutionException e) {
                throw new RuntimeException("Phase 2 UPU-List construction failed", e);
            }
        } else {
            sortedItems.forEach(buildOne);
        }
        return lists;
    }

    private Map<Integer, List<UtilityProbabilityList.Entry>> collectItemEntries_Parallel(
            MiningContext context) {
        List<Transaction> database = context.getDatabase();
        EntryCollectionTask rootTask = new EntryCollectionTask(database, context, 0, database.size());
        return executorPool.invoke(rootTask);
    }

    /**
     * Adaptive ForkJoin task for Phase-2a entry collection.
     *
     * <p>Recursively splits the transaction range at the midpoint until the range
     * fits within the leaf threshold (256 transactions).  Each leaf builds a local
     * {@code HashMap<itemId, List<Entry>>}; parent nodes merge children's maps by
     * appending entry lists for matching item IDs.
     *
     * <p>Uses the <em>fork-last</em> pattern: the left sub-range is forked while
     * the right sub-range is computed inline; the left result is then joined and
     * the right map is merged into the left in-place.
     */
    private final class EntryCollectionTask
            extends RecursiveTask<Map<Integer, List<UtilityProbabilityList.Entry>>> {

        /** Maximum transactions per leaf task — same leaf size as Phase-1 scan. */
        private static final int LEAF_SIZE = 256;

        private final List<Transaction> database;
        private final MiningContext context;
        private final int from;
        private final int to;

        EntryCollectionTask(List<Transaction> database, MiningContext context, int from, int to) {
            this.database = database;
            this.context = context;
            this.from = from;
            this.to = to;
        }

        @Override
        protected Map<Integer, List<UtilityProbabilityList.Entry>> compute() {
            int size = to - from;
            if (size <= LEAF_SIZE) {
                return computeLeaf();
            }
            int mid = from + size / 2;
            EntryCollectionTask left = new EntryCollectionTask(database, context, from, mid);
            EntryCollectionTask right = new EntryCollectionTask(database, context, mid, to);
            left.fork();
            Map<Integer, List<UtilityProbabilityList.Entry>> rightResult = right.compute();
            Map<Integer, List<UtilityProbabilityList.Entry>> leftResult = left.join();
            // Merge right into left in-place to avoid a third map allocation
            for (Map.Entry<Integer, List<UtilityProbabilityList.Entry>> e : rightResult.entrySet()) {
                leftResult.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).addAll(e.getValue());
            }
            return leftResult;
        }

        private Map<Integer, List<UtilityProbabilityList.Entry>> computeLeaf() {
            Map<Integer, List<UtilityProbabilityList.Entry>> localEntries = new HashMap<>();
            for (int i = from; i < to; i++) {
                Transaction trans = database.get(i);
                List<ItemInfo> validItems = extractSortedItems(trans, context);
                if (validItems.isEmpty()) continue;

                double[] suffixSums = SuffixSumCalculator.computeSuffixSums(validItems);

                for (int j = 0; j < validItems.size(); j++) {
                    ItemInfo info = validItems.get(j);
                    if (info.logProbability > -700.0) {
                        localEntries.computeIfAbsent(info.itemId, k -> new ArrayList<>())
                            .add(new UtilityProbabilityList.Entry(
                                trans.getTransactionId(),
                                info.utility,
                                suffixSums[j],
                                info.logProbability
                            ));
                    }
                }
            }
            return localEntries;
        }
    }

    private Map<Integer, List<UtilityProbabilityList.Entry>> collectItemEntries_Sequential(
            MiningContext context) {
        Map<Integer, List<UtilityProbabilityList.Entry>> entries = new HashMap<>();
        for (Transaction trans : context.getDatabase()) {
            List<ItemInfo> validItems = extractSortedItems(trans, context);
            if (validItems.isEmpty()) continue;

            double[] suffixSums = SuffixSumCalculator.computeSuffixSums(validItems);
            for (int j = 0; j < validItems.size(); j++) {
                ItemInfo info = validItems.get(j);
                if (info.logProbability > -700.0) {
                    entries.computeIfAbsent(info.itemId, k -> new ArrayList<>())
                        .add(new UtilityProbabilityList.Entry(
                            trans.getTransactionId(),
                            info.utility,
                            suffixSums[j],
                            info.logProbability
                        ));
                }
            }
        }
        return entries;
    }

    private List<ItemInfo> extractSortedItems(Transaction trans, MiningContext context) {
        List<ItemInfo> items = new ArrayList<>();
        ItemRanking ranking = context.getItemRanking();
        ProfitTable profitTable = context.getProfitTable();

        for (int item : trans.getItems()) {
            int rank = ranking.getRank(item);  // computed once, stored in ItemInfo
            if (rank < 0) continue;

            double profit = profitTable.getProfit(item);
            double prob = trans.getProbability(item);

            if (prob > 0) {
                double logProb = Math.log(prob);
                items.add(new ItemInfo(item, rank, trans.getQuantity(item), profit, logProb));
            }
        }

        items.sort(Comparator.comparingInt(info -> info.rank));

        return items;
    }


    private SearchEngine createSearchEngine(UPUListJoiner joiner, MiningContext context) {
        double initialThreshold = context.getThresholdCoordinator().getInitialThreshold();
        // Sentinel -1.0 disables EP pruning: EP ∈ [0,1] so EP < -1.0 - ε is always false
        double effectiveMinProb = config.isEpPruningEnabled() ? config.getMinProbability() : -1.0;
        boolean ptwuEnabled = config.isPtwuPruningEnabled();
        TopKPatternCollector collector = context.getCollector();
        ItemRanking ranking = context.getItemRanking();
        Map<Integer, UtilityProbabilityList> lists = context.getSingleItemLists();

        switch (config.getSearchStrategy()) {
            // ---- Exact strategies ----
            case BEST_FIRST:
                return new BestFirstSearchEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
            case BREADTH_FIRST:
                return new BreadthFirstSearchEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
            case IDDFS:
                return new IterativeDeepeningEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
            case SORTED_DFS:
                return new SortedDFSEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
            case TWO_PHASE_DFS:
                return new TwoPhaseDFSEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
            case RANDOM_DFS:
                return new RandomDFSEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold, 42L);
            case WORST_FIRST:
                return new WorstFirstSearchEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
            // ---- Approximate strategy ----
            case BEAM:
                return new BeamSearchEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold, config.getBeamWidth());
            default: // DFS
                return new PatternGrowthEngine(effectiveMinProb, ptwuEnabled, joiner, collector, ranking, lists, initialThreshold);
        }
    }

    private void logMiningStrategy(MiningContext context) {
        if (config.isDebugMode()) {
            System.err.printf("  Using search strategy: %s%n", config.getSearchStrategy());
            if (config.isApproximateStrategy()) {
                System.err.println("  WARNING: BEAM is approximate — results may differ from true top-k");
            }
        }
    }

    // =========================================================================
    // Helper Methods
    // =========================================================================

    private void phase3_Mining_Parallel(MiningContext context) {
        UPUListJoiner joiner = new UPUListJoiner();
        SearchEngine engine = createSearchEngine(joiner, context);
        logMiningStrategy(context);

        int globalCutoff = context.getItemRanking().findFirstIndexAboveThreshold(
            context.getThresholdCoordinator().getInitialThreshold());

        PrefixMiningTask rootTask = new PrefixMiningTask(
            engine,
            context.getItemRanking(),
            context.getSingleItemLists(),
            context.getThresholdCoordinator(),
            0,
            context.getItemRanking().size(),
            globalCutoff,
            config.getFineGrainThreshold(),
            config.isPtwuPruningEnabled()
        );

        executorPool.invoke(rootTask);
    }

    private void phase3_Mining_Sequential(MiningContext context) {
        UPUListJoiner joiner = new UPUListJoiner();
        SearchEngine engine = createSearchEngine(joiner, context);
        logMiningStrategy(context);

        int globalCutoff = context.getItemRanking().findFirstIndexAboveThreshold(
            context.getThresholdCoordinator().getInitialThreshold());

        List<Integer> sortedItems = context.getItemRanking().getSortedItems();
        Map<Integer, UtilityProbabilityList> lists = context.getSingleItemLists();

        PrintWriter thresholdLog = openThresholdLog();
        long phase5Start = System.currentTimeMillis();

        try {
            for (int i = 0; i < sortedItems.size(); i++) {
                int item = sortedItems.get(i);
                UtilityProbabilityList list = lists.get(item);
                if (list == null || list.entryCount == 0) continue;
                if (config.isPtwuPruningEnabled() &&
                    context.getThresholdCoordinator().shouldPrunePrefix(list.ptwu)) continue;

                int startIndex = Math.max(i + 1, globalCutoff);
                if (startIndex < sortedItems.size()) {
                    engine.exploreExtensions(list, startIndex);
                }

                if (thresholdLog != null) {
                    long elapsed = System.currentTimeMillis() - phase5Start;
                    thresholdLog.printf(Locale.ROOT, "%d,%.6f%n", elapsed, context.getCollector().admissionThreshold);
                }
            }
        } finally {
            if (thresholdLog != null) thresholdLog.close();
        }
    }

    private PrintWriter openThresholdLog() {
        if (!config.isThresholdLoggingEnabled()) return null;
        try {
            PrintWriter pw = new PrintWriter(new FileWriter(config.getThresholdLogPath()));
            pw.println("elapsed_ms,admission_threshold");
            return pw;
        } catch (Exception e) {
            System.err.println("[WARNING] Cannot open threshold log: " + e.getMessage());
            return null;
        }
    }
}
