package oop.domain.engine;

import oop.domain.model.UtilityProbabilityList;

/**
 * Common interface for all prefix-growth search traversal strategies.
 *
 * <p>All search engines share the same underlying procedure:
 * <ol>
 *   <li>For each candidate extension item {@code j} (rank &gt; prefix rank), join
 *       the prefix UPU-List with item {@code j}'s single-item UPU-List using
 *       {@link UPUListJoiner}.</li>
 *   <li>Apply three-tier pruning: EP, PTWU, and Positive Upper Bound.</li>
 *   <li>If the joined itemset's EU ≥ current threshold, admit it to
 *       {@link oop.domain.collection.TopKPatternCollector}.</li>
 *   <li>Recurse (or enqueue) the joined itemset for further extension.</li>
 * </ol>
 *
 * <p>Variants differ <em>only</em> in the order in which nodes are visited:
 * <ul>
 *   <li>{@link PatternGrowthEngine} — standard recursive DFS.</li>
 *   <li>{@link SortedDFSEngine} — DFS with best-child-first reordering at each level.</li>
 *   <li>{@link TwoPhaseDFSEngine} — look-ahead evaluation pass before deep recursion.</li>
 *   <li>{@link BestFirstSearchEngine} — max-PUB priority queue (greedy).</li>
 *   <li>{@link WorstFirstSearchEngine} — min-PUB priority queue (deliberate suboptimal).</li>
 *   <li>{@link BreadthFirstSearchEngine} — FIFO queue (level-by-level).</li>
 *   <li>{@link IterativeDeepeningEngine} — repeated DFS with increasing depth limits.</li>
 *   <li>{@link RandomDFSEngine} — DFS with per-level Fisher-Yates shuffle.</li>
 *   <li>{@link BeamSearchEngine} — approximate BFS pruned to {@code beamWidth} candidates.</li>
 * </ul>
 *
 * <p><b>Correctness guarantee:</b> all implementations except {@code BeamSearchEngine} are
 * <em>exact</em> — they visit every non-pruned node and return the true top-k patterns.
 *
 * @see UPUListJoiner
 * @see oop.domain.collection.TopKPatternCollector
 */
public interface SearchEngine {

    /**
     * Explores all valid extensions of the given prefix itemset.
     *
     * <p>The implementation may recurse, enqueue, or iterate over candidate
     * extension items starting from {@code startIndex} in the PTWU-sorted item list.
     * Each discovered pattern is offered to the collector via
     * {@link oop.domain.collection.TopKPatternCollector#tryCollect}.
     *
     * @param prefix     UPU-List of the current prefix itemset
     * @param startIndex first index in the sorted item list to consider as the next extension;
     *                   typically {@code prefixRank + 1} or the global cutoff, whichever is larger
     */
    void exploreExtensions(UtilityProbabilityList prefix, int startIndex);
}
