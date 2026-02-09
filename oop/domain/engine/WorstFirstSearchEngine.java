package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Worst-First Search engine: always expands the node with the <em>lowest</em>
 * Positive Upper Bound first — the inverse of Best-First Search.
 *
 * <p>Maintains a min-priority queue ordered by {@code positiveUpperBound} ascending.
 * This deliberately explores the least promising nodes first, serving as a
 * worst-case performance baseline.
 *
 * <p><b>Purpose:</b> benchmarking and validation. By comparing runtime against
 * {@link BestFirstSearchEngine}, one can quantify how much traversal order matters
 * for pruning effectiveness. Also validates that the multi-tier pruning framework
 * guarantees correctness regardless of the expansion order.
 *
 * <p><b>Correctness guarantee:</b> EXACT — same completeness as Best-First.
 * All non-pruned nodes are eventually visited; only the order differs.
 * <br><b>Classification:</b> deliberately suboptimal; rarely used outside benchmarks.
 */
public final class WorstFirstSearchEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;

    public WorstFirstSearchEngine(double minProbability,
                                   boolean ptwuPruningEnabled,
                                   UPUListJoiner joiner,
                                   TopKPatternCollector collector,
                                   ItemRanking itemRanking,
                                   Map<Integer, UtilityProbabilityList> singleItemLists,
                                   double initialThreshold) {
        this.minProbability = minProbability;
        this.ptwuPruningEnabled = ptwuPruningEnabled;
        this.joiner = joiner;
        this.collector = collector;
        this.sortedItems = itemRanking.getSortedItems();
        this.singleItemLists = singleItemLists;
        this.initialThreshold = initialThreshold;
    }

    @Override
    public void exploreExtensions(UtilityProbabilityList prefix, int startIndex) {
        // Min-heap on positiveUpperBound — least promising patterns expanded first
        PriorityQueue<SearchNode> pq = new PriorityQueue<>(
            Comparator.comparingDouble((SearchNode n) -> n.list.positiveUpperBound)
        );
        pq.offer(new SearchNode(prefix, startIndex));

        while (!pq.isEmpty()) {
            SearchNode node = pq.poll();
            UtilityProbabilityList current = node.list;

            double currentThreshold = collector.admissionThreshold;
            if (ptwuPruningEnabled && current.ptwu < currentThreshold - EPSILON) continue;
            if (current.positiveUpperBound < currentThreshold - EPSILON) continue;

            for (int i = node.startIndex; i < sortedItems.size(); i++) {
                int extItem = sortedItems.get(i);
                UtilityProbabilityList extList = singleItemLists.get(extItem);
                if (extList == null) continue;

                UtilityProbabilityList joined = joiner.join(current, extList, extItem, currentThreshold);
                if (joined == null || joined.entryCount == 0) continue;

                if (joined.existentialProbability < minProbability - EPSILON) continue;
                if (ptwuPruningEnabled && joined.ptwu < currentThreshold - EPSILON) continue;
                if (joined.positiveUpperBound < currentThreshold - EPSILON) continue;

                if (joined.expectedUtility >= currentThreshold - EPSILON) {
                    collector.tryCollect(joined);
                    currentThreshold = collector.admissionThreshold;
                }

                pq.offer(new SearchNode(joined, i + 1));
            }
        }
    }
}
