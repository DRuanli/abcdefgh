package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Two-Phase DFS engine: eager look-ahead evaluation followed by pruned deep DFS.
 *
 * <p>At each recursive call, performs two passes:
 * <ol>
 *   <li><b>Phase 1 — Look-ahead:</b> evaluates <em>all</em> immediate children
 *       (1-extension itemsets) and admits any that qualify. This eagerly raises the
 *       admission threshold before the expensive deep recursion begins.</li>
 *   <li><b>Phase 2 — DFS:</b> recursively explores children that survive the
 *       (now higher) threshold, enabling more aggressive pruning of unpromising subtrees.</li>
 * </ol>
 *
 * <p>Closely mirrors the two-phase principle used in TKO/TKU algorithms for
 * certain-database top-k HUIM.  The first pass corresponds to the "raise threshold"
 * step; the second pass corresponds to the "extend and prune" step.
 *
 * <p><b>Correctness guarantee:</b> EXACT — both passes enumerate the same candidates;
 * no extension is skipped.
 * <br><b>Memory:</b> O(depth × branching_factor) — children list at each level.
 */
public final class TwoPhaseDFSEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;

    public TwoPhaseDFSEngine(double minProbability,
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

        // PHASE 1: Look-ahead — evaluate all immediate children and collect top-k candidates
        // This eagerly raises the admission threshold before deep recursion
        List<SearchNode> survivors = new ArrayList<>();
        for (int i = startIndex; i < sortedItems.size(); i++) {
            int extItem = sortedItems.get(i);
            UtilityProbabilityList extList = singleItemLists.get(extItem);
            if (extList == null) continue;

            UtilityProbabilityList joined = joiner.join(prefix, extList, extItem, currentThreshold);
            if (joined == null || joined.entryCount == 0) continue;

            if (joined.existentialProbability < minProbability - EPSILON) continue;
            if (ptwuPruningEnabled && joined.ptwu < currentThreshold - EPSILON) continue;
            if (joined.positiveUpperBound < currentThreshold - EPSILON) continue;

            if (joined.expectedUtility >= currentThreshold - EPSILON) {
                collector.tryCollect(joined);
                currentThreshold = collector.admissionThreshold;
            }

            survivors.add(new SearchNode(joined, i + 1));
        }

        if (survivors.isEmpty()) return;

        // PHASE 2: DFS with raised threshold — only recurse into survivors
        // Re-read threshold after phase 1 (it may have risen substantially)
        double raisedThreshold = collector.admissionThreshold;
        for (SearchNode child : survivors) {
            // Re-check viability under the now-higher threshold
            if (ptwuPruningEnabled && child.list.ptwu < raisedThreshold - EPSILON) continue;
            if (child.list.positiveUpperBound < raisedThreshold - EPSILON) continue;
            exploreExtensions(child.list, child.startIndex);
            // Refresh after each subtree in case it raised the threshold further
            raisedThreshold = collector.admissionThreshold;
        }
    }
}
