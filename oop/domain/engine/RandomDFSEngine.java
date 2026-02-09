package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Random DFS engine: standard depth-first recursion with randomly shuffled extension order.
 *
 * <p>At each level, the candidate extension indices are Fisher-Yates shuffled
 * using a seeded {@link java.util.Random}, then visited in that random order.
 * The actual {@code startIndex} passed to recursive calls is still
 * {@code idx + 1} (the original rank), preserving the canonical prefix-growth
 * enumeration and preventing duplicate pattern generation.
 *
 * <p><b>Purpose:</b> randomization breaks systematic worst-case orderings;
 * useful for anytime algorithms, sensitivity analysis, and measuring how much
 * traversal order affects pruning effectiveness in practice.
 *
 * <p><b>Correctness guarantee:</b> EXACT — only the visit order changes.
 * <br><b>Reproducibility:</b> results depend on the seed; use a fixed seed for reproducibility.
 * <br><b>Memory:</b> O(depth) stack + O(branching_factor) per-level index array.
 */
public final class RandomDFSEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;
    private final Random rng;

    public RandomDFSEngine(double minProbability,
                            boolean ptwuPruningEnabled,
                            UPUListJoiner joiner,
                            TopKPatternCollector collector,
                            ItemRanking itemRanking,
                            Map<Integer, UtilityProbabilityList> singleItemLists,
                            double initialThreshold,
                            long seed) {
        this.minProbability = minProbability;
        this.ptwuPruningEnabled = ptwuPruningEnabled;
        this.joiner = joiner;
        this.collector = collector;
        this.sortedItems = itemRanking.getSortedItems();
        this.singleItemLists = singleItemLists;
        this.initialThreshold = initialThreshold;
        this.rng = new Random(seed);
    }

    @Override
    public void exploreExtensions(UtilityProbabilityList prefix, int startIndex) {
        if (ptwuPruningEnabled && prefix.ptwu < collector.admissionThreshold - EPSILON) return;

        double currentThreshold = collector.admissionThreshold;

        // Build shuffled list of candidate extension indices
        int rangeSize = sortedItems.size() - startIndex;
        if (rangeSize <= 0) return;

        int[] indices = new int[rangeSize];
        for (int k = 0; k < rangeSize; k++) indices[k] = startIndex + k;

        // Fisher-Yates shuffle
        for (int k = rangeSize - 1; k > 0; k--) {
            int swap = rng.nextInt(k + 1);
            int tmp = indices[k];
            indices[k] = indices[swap];
            indices[swap] = tmp;
        }

        for (int idx : indices) {
            int extItem = sortedItems.get(idx);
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

            // CRITICAL: recurse with idx+1 (original rank), not shuffled position
            exploreExtensions(joined, idx + 1);
            // Refresh after recursion — subtree may have raised the threshold
            currentThreshold = collector.admissionThreshold;
        }
    }
}
