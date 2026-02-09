package oop.application;

import oop.infrastructure.util.ValidationUtils;

/**
 * Immutable value object encapsulating all user-facing mining parameters.
 *
 * <p>Constructed exclusively via the nested {@link Builder}, which validates each
 * parameter before allowing {@link Builder#build()} to succeed.
 *
 * <h3>Key parameters</h3>
 * <ul>
 *   <li><b>k</b> — number of top-utility patterns to return.</li>
 *   <li><b>minProbability</b> — minimum existential probability threshold for
 *       pattern admission ({@code ∈ [0, 1]}).</li>
 *   <li><b>searchStrategy</b> — controls Phase-5 prefix-growth traversal order.</li>
 *   <li><b>parallelizationScope</b> — which phases execute in parallel.</li>
 *   <li><b>parallelism</b> — ForkJoinPool thread count.</li>
 *   <li><b>fineGrainThreshold</b> — below this range size, one task per item
 *       is created to maximise ForkJoin work-stealing granularity.</li>
 * </ul>
 *
 * <p>All fields are accessed through read-only getters.  The class is {@code final}
 * and the Builder makes a defensive copy of every field, so sharing a
 * {@code MiningConfiguration} across threads is safe.
 */
public final class MiningConfiguration {

    /**
     * Controls which phases execute in parallel vs. sequential mode.
     *
     * <p>Used for the EX1 parallelization-scope experiment to isolate the
     * contribution of each parallel phase to overall speedup.
     */
    public enum ParallelizationScope {
        /** All phases run sequentially (no ForkJoinPool). */
        SEQUENTIAL,
        /** Phases 1-2 parallel, Phase 5 sequential. */
        PARALLEL_PREP,
        /** Phases 1-2 sequential, Phase 5 parallel (ForkJoin). */
        PARALLEL_MINING,
        /** All parallelizable phases run in parallel (default). */
        FULL_PARALLEL
    }

    /**
     * Search traversal strategy variants for Phase-5 pattern exploration.
     *
     * <p>Strategies marked <em>exact</em> are guaranteed to return the true top-k
     * patterns for any input; strategies marked <em>approximate</em> may miss some
     * patterns.  The default is {@link #DFS}.
     */
    public enum SearchStrategy {
        // ---- EXACT strategies (guaranteed to find true top-k) ----
        /** Recursive depth-first search (default, baseline). */
        DFS,
        /** Best-First: expand highest-PUB pattern first (priority queue). Common. */
        BEST_FIRST,
        /** Breadth-First: explore by itemset size, smallest first (FIFO queue). Common. */
        BREADTH_FIRST,
        /** Iterative Deepening DFS: increasing depth limits, BFS-order with DFS memory. */
        IDDFS,
        /** Sorted DFS: branch-and-bound best-child-first ordering at each level. Common. */
        SORTED_DFS,
        /** Two-Phase DFS: eager look-ahead pass then DFS with raised threshold. Common. */
        TWO_PHASE_DFS,
        /** Random DFS: shuffled extension order per level, breaks systematic bias. Rare. */
        RANDOM_DFS,
        /** Worst-First: min-PUB priority queue (inverse of Best-First). Rare/baseline. */
        WORST_FIRST,

        // ---- APPROXIMATE strategy (may miss some top-k patterns) ----
        /**
         * Beam Search: level-by-level BFS pruned to top-beamWidth candidates.
         * WARNING: APPROXIMATE — may return fewer or different patterns than the true top-k.
         */
        BEAM
    }

    /**
     * Returns {@code true} if the configured search strategy is approximate
     * (i.e., may not return the true top-k patterns for all inputs).
     *
     * @return {@code true} for {@link SearchStrategy#BEAM}; {@code false} for all exact strategies
     */
    public boolean isApproximateStrategy() {
        return searchStrategy == SearchStrategy.BEAM;
    }

    private final int k;
    private final double minProbability;
    private final int parallelism;
    private final boolean debugMode;
    private final boolean verboseMode;
    private final SearchStrategy searchStrategy;
    private final int beamWidth;
    private final ParallelizationScope parallelizationScope;
    private final int fineGrainThreshold;
    private final boolean epPruningEnabled;
    private final boolean ptwuPruningEnabled;
    private final String thresholdLogPath;

    private MiningConfiguration(Builder builder) {
        this.k = builder.k;
        this.minProbability = builder.minProbability;
        this.parallelism = builder.parallelism;
        this.debugMode = builder.debugMode;
        this.verboseMode = builder.verboseMode;
        this.searchStrategy = builder.searchStrategy;
        this.beamWidth = builder.beamWidth;
        this.parallelizationScope = builder.parallelizationScope;
        this.fineGrainThreshold = builder.fineGrainThreshold;
        this.epPruningEnabled = builder.epPruningEnabled;
        this.ptwuPruningEnabled = builder.ptwuPruningEnabled;
        this.thresholdLogPath = builder.thresholdLogPath;
    }

    public int getK() { return k; }
    public double getMinProbability() { return minProbability; }
    public int getParallelism() { return parallelism; }
    public boolean isDebugMode() { return debugMode; }
    public boolean isVerboseMode() { return verboseMode; }
    public SearchStrategy getSearchStrategy() { return searchStrategy; }
    public int getBeamWidth() { return beamWidth; }
    public ParallelizationScope getParallelizationScope() { return parallelizationScope; }
    public int getFineGrainThreshold() { return fineGrainThreshold; }
    public boolean isEpPruningEnabled() { return epPruningEnabled; }
    public boolean isPtwuPruningEnabled() { return ptwuPruningEnabled; }
    public String getThresholdLogPath() { return thresholdLogPath; }
    public boolean isThresholdLoggingEnabled() { return thresholdLogPath != null && !thresholdLogPath.isEmpty(); }

    /**
     * Fluent builder for {@link MiningConfiguration}.
     *
     * <p>Defaults:
     * <ul>
     *   <li>{@code parallelism} — number of available processors</li>
     *   <li>{@code searchStrategy} — {@link SearchStrategy#DFS}</li>
     *   <li>{@code beamWidth} — 100</li>
     *   <li>{@code parallelizationScope} — {@link ParallelizationScope#FULL_PARALLEL}</li>
     *   <li>{@code fineGrainThreshold} — 16</li>
     *   <li>EP and PTWU pruning — enabled</li>
     * </ul>
     */
    public static class Builder {
        private int k;
        private double minProbability;
        private int parallelism = Runtime.getRuntime().availableProcessors();
        private boolean debugMode = false;
        private boolean verboseMode = false;
        private SearchStrategy searchStrategy = SearchStrategy.DFS;
        private int beamWidth = 100;
        private ParallelizationScope parallelizationScope = ParallelizationScope.FULL_PARALLEL;
        private int fineGrainThreshold = 16;
        private boolean epPruningEnabled = true;
        private boolean ptwuPruningEnabled = true;
        private String thresholdLogPath = null;

        public Builder setK(int k) {
            ValidationUtils.validatePositive(k, "k");
            this.k = k;
            return this;
        }

        public Builder setMinProbability(double minProb) {
            ValidationUtils.validateProbability(minProb, "minProbability");
            this.minProbability = minProb;
            return this;
        }

        public Builder setParallelism(int parallelism) {
            ValidationUtils.validatePositive(parallelism, "parallelism");
            this.parallelism = parallelism;
            return this;
        }

        public Builder setDebugMode(boolean debug) {
            this.debugMode = debug;
            return this;
        }

        public Builder setVerboseMode(boolean verbose) {
            this.verboseMode = verbose;
            if (verbose) this.debugMode = true;
            return this;
        }

        public Builder setSearchStrategy(SearchStrategy strategy) {
            if (strategy == null) throw new IllegalArgumentException("searchStrategy cannot be null");
            this.searchStrategy = strategy;
            return this;
        }

        public Builder setBeamWidth(int width) {
            ValidationUtils.validatePositive(width, "beamWidth");
            this.beamWidth = width;
            return this;
        }

        public Builder setParallelizationScope(ParallelizationScope scope) {
            if (scope == null) throw new IllegalArgumentException("parallelizationScope cannot be null");
            this.parallelizationScope = scope;
            return this;
        }

        public Builder setFineGrainThreshold(int threshold) {
            ValidationUtils.validatePositive(threshold, "fineGrainThreshold");
            this.fineGrainThreshold = threshold;
            return this;
        }

        public Builder setEpPruningEnabled(boolean enabled) {
            this.epPruningEnabled = enabled;
            return this;
        }

        public Builder setPtwuPruningEnabled(boolean enabled) {
            this.ptwuPruningEnabled = enabled;
            return this;
        }

        public Builder setThresholdLogPath(String path) {
            this.thresholdLogPath = path;
            return this;
        }

        public MiningConfiguration build() {
            if (k <= 0) {
                throw new IllegalStateException("k must be set and positive");
            }
            return new MiningConfiguration(this);
        }
    }
}
