package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Iterative Deepening DFS (IDDFS) engine: repeated DFS with increasing depth limits.
 *
 * <p>Runs DFS multiple times with limits 1, 2, 3, … until all reachable nodes have
 * been visited. At depth limit {@code d}, only patterns with at most {@code d}
 * extensions beyond the prefix are explored:
 * <ul>
 *   <li>Pass 1: all 2-itemsets (prefix + 1 extension).</li>
 *   <li>Pass 2: all 2-itemsets and 3-itemsets.</li>
 *   <li>Pass d: all patterns up to size (prefix_size + d).</li>
 * </ul>
 *
 * <p>This achieves the same level-ordering as BFS while using only O(depth) stack
 * space per pass.  The admission threshold rises from small patterns first, enabling
 * stronger pruning in subsequent passes with tighter thresholds.
 *
 * <p>The total recomputation cost is bounded by O(b × T_DFS) where b is the effective
 * branching factor after pruning — typically small — making IDDFS practical.
 *
 * <p>The loop terminates early if a pass completes without any node being cut off by the
 * depth limit ({@code !foundCutoff}), indicating the full search space has been explored.
 *
 * <p><b>Correctness guarantee:</b> EXACT — equivalent to full DFS over all reachable nodes.
 * <br><b>Memory:</b> O(depth) per pass.
 */
public final class IterativeDeepeningEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;

    public IterativeDeepeningEngine(double minProbability,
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
        int maxPossibleDepth = sortedItems.size() - startIndex;
        for (int depthLimit = 1; depthLimit <= maxPossibleDepth; depthLimit++) {
            boolean foundCutoff = dfsWithLimit(prefix, startIndex, 0, depthLimit);
            // If no node was cut off by the depth limit, all reachable nodes have been explored
            if (!foundCutoff) break;
        }
    }

    /**
     * DFS with depth limit. Returns true if any node was cut off by the depth limit
     * (indicating there may be more patterns to find in a deeper pass).
     */
    private boolean dfsWithLimit(UtilityProbabilityList current, int startIndex,
                                  int currentDepth, int depthLimit) {
        if (currentDepth >= depthLimit) {
            // Depth limit reached — signal that unexplored nodes exist
            return true;
        }

        if (ptwuPruningEnabled && current.ptwu < collector.admissionThreshold - EPSILON) {
            return false;
        }

        double currentThreshold = collector.admissionThreshold;
        boolean cutoffOccurred = false;

        for (int i = startIndex; i < sortedItems.size(); i++) {
            int extItem = sortedItems.get(i);
            UtilityProbabilityList extList = singleItemLists.get(extItem);
            if (extList == null) continue;

            UtilityProbabilityList joined = joiner.join(current, extList, extItem, currentThreshold);
            if (joined == null || joined.entryCount == 0) continue;

            // Multi-tier pruning
            if (joined.existentialProbability < minProbability - EPSILON) continue;
            if (ptwuPruningEnabled && joined.ptwu < currentThreshold - EPSILON) continue;
            if (joined.positiveUpperBound < currentThreshold - EPSILON) continue;

            if (joined.expectedUtility >= currentThreshold - EPSILON) {
                collector.tryCollect(joined);
                currentThreshold = collector.admissionThreshold;
            }

            cutoffOccurred |= dfsWithLimit(joined, i + 1, currentDepth + 1, depthLimit);
        }

        return cutoffOccurred;
    }
}
