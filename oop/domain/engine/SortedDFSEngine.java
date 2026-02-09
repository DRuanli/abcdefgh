package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Sorted DFS engine: branch-and-bound with best-child-first reordering at each level.
 *
 * <p>At each recursive level, all immediate children are computed and sorted by
 * {@code positiveUpperBound} descending before any recursion begins.  This ensures
 * the most promising subtree (highest PUB) is explored first, raising the admission
 * threshold faster and enabling earlier pruning of weaker siblings.
 *
 * <p>Compared to plain DFS ({@link PatternGrowthEngine}), this engine performs an
 * additional O(b log b) sort per level (where b is the branching factor) but may
 * visit significantly fewer total nodes by discovering high-EU patterns earlier.
 *
 * <p>After the initial breadth-wise collection pass, the raised threshold is re-checked
 * before each recursive call to skip children that are no longer viable.
 *
 * <p><b>Correctness guarantee:</b> EXACT — all non-pruned nodes are visited.
 * <br><b>Memory:</b> O(depth × branching_factor) — children list at each level.
 * <br><b>Classification:</b> branch-and-bound, commonly used in data mining (e.g., EFIM-Closed).
 */
public final class SortedDFSEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;

    public SortedDFSEngine(double minProbability,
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
        if (ptwuPruningEnabled && prefix.ptwu < collector.admissionThreshold - EPSILON) return;

        double currentThreshold = collector.admissionThreshold;

        // Collect and evaluate all immediate children
        List<SearchNode> children = new ArrayList<>();
        for (int i = startIndex; i < sortedItems.size(); i++) {
            int extItem = sortedItems.get(i);
            UtilityProbabilityList extList = singleItemLists.get(extItem);
            if (extList == null) continue;

            UtilityProbabilityList joined = joiner.join(prefix, extList, extItem, currentThreshold);
            if (joined == null || joined.entryCount == 0) continue;

            if (joined.existentialProbability < minProbability - EPSILON) continue;
            if (ptwuPruningEnabled && joined.ptwu < currentThreshold - EPSILON) continue;
            if (joined.positiveUpperBound < currentThreshold - EPSILON) continue;

            // Admit pattern if EU qualifies
            if (joined.expectedUtility >= currentThreshold - EPSILON) {
                collector.tryCollect(joined);
                currentThreshold = collector.admissionThreshold;
            }

            children.add(new SearchNode(joined, i + 1));
        }

        if (children.isEmpty()) return;

        // Sort by PUB descending: best subtree first (branch-and-bound ordering)
        children.sort(Comparator.comparingDouble(
            (SearchNode n) -> n.list.positiveUpperBound).reversed());

        // Recurse in sorted order with refreshed threshold after each subtree
        for (SearchNode child : children) {
            double refreshedThreshold = collector.admissionThreshold;
            if (ptwuPruningEnabled && child.list.ptwu < refreshedThreshold - EPSILON) continue;
            if (child.list.positiveUpperBound < refreshedThreshold - EPSILON) continue;
            exploreExtensions(child.list, child.startIndex);
        }
    }
}
