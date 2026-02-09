package oop.infrastructure.computation;

import oop.domain.model.ProfitTable;
import oop.domain.model.Transaction;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.ForkJoinPool;

import static oop.infrastructure.util.NumericalConstants.LOG_ZERO;

/**
 * Phase-1 computation: Positive Transaction-Weighted Utility (PTWU) and
 * per-item Existential Probability (EP) in a single database scan.
 *
 * <h3>Definitions</h3>
 * <pre>
 *   PTU(T)    = Σ_{i ∈ T, profit(i) > 0} profit(i) × quantity(i)   [positive utility of T]
 *   PTWU(i)   = Σ_{T ∋ i} PTU(T)                                   [monotone EU upper bound for item i]
 *   logComp(i)= Σ_{T ∋ i} log(1 − P(i, T))                         [accumulated for EP]
 *   EP(i)     = 1 − exp(logComp(i))                                 [existential probability of item i]
 * </pre>
 *
 * <h3>Implementation strategy</h3>
 * <ul>
 *   <li>Profits are cached in a {@code double[]} indexed by item ID to avoid
 *       {@link java.util.HashMap} lookup overhead in the hot scan loop.</li>
 *   <li>Parallel mode partitions the database into contiguous chunks, one per
 *       thread.  Each thread writes into private array accumulators (no locking)
 *       which are merged via element-wise addition after all tasks complete.</li>
 *   <li>Sequential mode performs the same two-pass logic (PTU then distribute)
 *       in a single loop without threading overhead.</li>
 * </ul>
 *
 * <p>PTWU excludes negative-profit items from PTU, so it remains a valid upper
 * bound for {@code EU(X)} even when some items have negative utility.
 */
public final class PTWUCalculator {

    private final ProfitTable profitTable;
    private final int maxItemId;

    /**
     * Profit values indexed by item ID for O(1) cache-friendly access.
     * Items not in the profit table retain their default zero value.
     */
    private final double[] profitCache;

    /**
     * Constructs a calculator for the given profit table.
     *
     * @param profitTable profit lookup; used to build the internal profit cache
     */
    public PTWUCalculator(ProfitTable profitTable) {
        this.profitTable = profitTable;
        this.maxItemId = profitTable.getAllItems().stream()
            .mapToInt(Integer::intValue).max().orElse(0);
        this.profitCache = new double[maxItemId + 1];
        for (int id : profitTable.getAllItems()) {
            profitCache[id] = profitTable.getProfit(id);
        }
    }

    /**
     * Immutable result from a single-pass Phase-1 computation.
     *
     * <p>Both maps are unmodifiable after construction and may be read
     * by downstream phases without defensive copying.
     */
    public static final class Phase1Result {
        /** PTWU per item: {@code item → PTWU(item)}. */
        public final Map<Integer, Double> ptwu;
        /** Existential probability per item: {@code item → EP(item)}. */
        public final Map<Integer, Double> ep;

        Phase1Result(Map<Integer, Double> ptwu, Map<Integer, Double> ep) {
            this.ptwu = Collections.unmodifiableMap(ptwu);
            this.ep = Collections.unmodifiableMap(ep);
        }
    }

    /**
     * Thread-local accumulator for parallel Phase-1 tasks.
     *
     * <p>Uses primitive {@code double[]} arrays indexed by item ID for
     * cache-friendly, boxing-free accumulation; merged via simple array
     * addition after all tasks complete.
     */
    private static final class Phase1Accumulator {
        final double[] ptwu;
        final double[] logComp;

        Phase1Accumulator(int size) {
            this.ptwu = new double[size];
            this.logComp = new double[size];
        }
    }

    /**
     * Computes both PTWU and EP for all items in a single parallel database scan.
     *
     * <p>The database is split recursively via a {@link Phase1ScanTask} (leaf threshold
     * 256 transactions).  Work-stealing automatically rebalances load across threads
     * without manual chunk calculation — beneficial when transaction density varies.
     *
     * @param database list of all transactions
     * @param executor ForkJoinPool that executes the recursive scan tasks
     * @return combined PTWU and EP maps for all items
     */
    public Phase1Result computePhase1_Parallel(List<Transaction> database, ForkJoinPool executor) {
        int arraySize = maxItemId + 1;
        Phase1ScanTask rootTask = new Phase1ScanTask(database, 0, database.size(), arraySize);
        Phase1Accumulator result = executor.invoke(rootTask);
        return buildPhase1Result(result.ptwu, result.logComp);
    }

    /**
     * Adaptive ForkJoin task for the Phase-1 database scan.
     *
     * <p>Recursively splits the transaction range at the midpoint until the range
     * fits within the leaf threshold (256 transactions), then computes PTWU and
     * log-complement accumulators for that leaf.  Parent nodes merge children's
     * results via element-wise addition in-place (no extra allocation).
     *
     * <p>Uses the <em>fork-last</em> pattern: the left sub-range is forked while
     * the right sub-range is computed on the current thread; both are then joined.
     * This avoids one redundant task-creation and scheduling step per split.
     */
    private final class Phase1ScanTask extends RecursiveTask<Phase1Accumulator> {

        /** Maximum transactions per leaf task — sized for L2 cache friendliness. */
        private static final int LEAF_SIZE = 256;

        private final List<Transaction> database;
        private final int from;
        private final int to;
        private final int arraySize;

        Phase1ScanTask(List<Transaction> database, int from, int to, int arraySize) {
            this.database = database;
            this.from = from;
            this.to = to;
            this.arraySize = arraySize;
        }

        @Override
        protected Phase1Accumulator compute() {
            int size = to - from;
            if (size <= LEAF_SIZE) {
                return computeLeaf();
            }
            int mid = from + size / 2;
            Phase1ScanTask left = new Phase1ScanTask(database, from, mid, arraySize);
            Phase1ScanTask right = new Phase1ScanTask(database, mid, to, arraySize);
            left.fork();
            Phase1Accumulator rightResult = right.compute();
            Phase1Accumulator leftResult = left.join();
            // Merge right into left in-place to avoid allocating a third array
            for (int i = 0; i < arraySize; i++) {
                leftResult.ptwu[i] += rightResult.ptwu[i];
                leftResult.logComp[i] += rightResult.logComp[i];
            }
            return leftResult;
        }

        private Phase1Accumulator computeLeaf() {
            Phase1Accumulator local = new Phase1Accumulator(arraySize);
            for (int i = from; i < to; i++) {
                Transaction trans = database.get(i);
                Set<Integer> items = trans.getItems();
                double ptu = 0.0;
                for (int item : items) {
                    if (item > maxItemId) continue;
                    if (profitCache[item] > 0) {
                        ptu += profitCache[item] * trans.getQuantity(item);
                    }
                    local.logComp[item] += ProbabilityModel.logComplement(
                        trans.getProbability(item));
                }
                for (int item : items) {
                    if (item > maxItemId) continue;
                    local.ptwu[item] += ptu;
                }
            }
            return local;
        }
    }

    /**
     * Computes both PTWU and EP in a single sequential database scan.
     *
     * <p>Mirrors the logic of {@link #computePhase1_Parallel} without threading
     * overhead.  Used when {@code ParallelizationScope} is {@code SEQUENTIAL}
     * or {@code PARALLEL_MINING}.
     *
     * @param database list of all transactions
     * @return combined PTWU and EP maps for all items
     */
    public Phase1Result computePhase1_Sequential(List<Transaction> database) {
        int arraySize = maxItemId + 1;
        double[] ptwu = new double[arraySize];
        double[] logComp = new double[arraySize];

        for (Transaction trans : database) {
            Set<Integer> items = trans.getItems();
            double ptu = 0.0;

            for (int item : items) {
                if (item > maxItemId) continue;
                if (profitCache[item] > 0) {
                    ptu += profitCache[item] * trans.getQuantity(item);
                }
                logComp[item] += ProbabilityModel.logComplement(trans.getProbability(item));
            }

            for (int item : items) {
                if (item > maxItemId) continue;
                ptwu[item] += ptu;
            }
        }

        return buildPhase1Result(ptwu, logComp);
    }

    /**
     * Converts raw array accumulators into {@link Phase1Result} maps.
     *
     * <p>Only items that actually appeared in at least one transaction are included
     * (detected by non-zero PTWU or non-zero log-complement accumulation).
     * Items present in the profit table but never observed get EP = 0 and are
     * filtered out by the EP threshold in Phase 1 anyway.
     *
     * <p>EP is computed as {@code 1 − exp(logComp)} with a special case:
     * if {@code logComp ≤ LOG_ZERO} (item appears in every transaction), EP is clamped to 1.0.
     *
     * @param ptwuArr   global PTWU accumulator array indexed by item ID
     * @param logCompArr global log-complement accumulator array indexed by item ID
     * @return immutable Phase1Result
     */
    private Phase1Result buildPhase1Result(double[] ptwuArr, double[] logCompArr) {
        Map<Integer, Double> ptwuMap = new HashMap<>();
        Map<Integer, Double> epMap = new HashMap<>();

        for (int item : profitTable.getAllItems()) {
            double lc = logCompArr[item];
            double p = ptwuArr[item];
            if (p != 0.0 || lc != 0.0) {
                ptwuMap.put(item, p);
                epMap.put(item, (lc <= LOG_ZERO) ? 1.0 : 1.0 - Math.exp(lc));
            }
        }

        return new Phase1Result(ptwuMap, epMap);
    }
}
