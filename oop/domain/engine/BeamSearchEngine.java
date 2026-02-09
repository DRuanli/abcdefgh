package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Beam Search engine: level-by-level BFS with bounded beam width.
 *
 * <p>At each depth level, all extensions of the current beam are computed, pruned,
 * and the resulting candidates are sorted by {@code positiveUpperBound} descending.
 * Only the top {@code beamWidth} candidates are retained as the beam for the next level.
 * This aggressively limits memory and computation at the cost of completeness.
 *
 * <p><b>WARNING: APPROXIMATE strategy.</b> Patterns whose containing subtrees fall
 * outside the beam at any level will never be discovered. The true top-k may differ
 * from the returned results.
 *
 * <p>The beam width controls the precision–performance trade-off:
 * <ul>
 *   <li>Small beam (e.g., 10): fast but potentially incomplete.</li>
 *   <li>Large beam (e.g., 1000): slower but closer to complete BFS.</li>
 *   <li>Beam = ∞: equivalent to BFS ({@link BreadthFirstSearchEngine}).</li>
 * </ul>
 *
 * <p>Use for performance-vs-completeness studies only; switch to any exact engine
 * for publication-quality results.
 */
public final class BeamSearchEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;
    private final int beamWidth;

    public BeamSearchEngine(double minProbability,
                             boolean ptwuPruningEnabled,
                             UPUListJoiner joiner,
                             TopKPatternCollector collector,
                             ItemRanking itemRanking,
                             Map<Integer, UtilityProbabilityList> singleItemLists,
                             double initialThreshold,
                             int beamWidth) {
        this.minProbability = minProbability;
        this.ptwuPruningEnabled = ptwuPruningEnabled;
        this.joiner = joiner;
        this.collector = collector;
        this.sortedItems = itemRanking.getSortedItems();
        this.singleItemLists = singleItemLists;
        this.initialThreshold = initialThreshold;
        this.beamWidth = beamWidth;
    }

    @Override
    public void exploreExtensions(UtilityProbabilityList prefix, int startIndex) {
        List<SearchNode> currentLevel = new ArrayList<>();
        currentLevel.add(new SearchNode(prefix, startIndex));

        while (!currentLevel.isEmpty()) {
            List<SearchNode> nextLevel = new ArrayList<>();
            double currentThreshold = collector.admissionThreshold;

            for (SearchNode node : currentLevel) {
                if (ptwuPruningEnabled && node.list.ptwu < currentThreshold - EPSILON) continue;

                for (int i = node.startIndex; i < sortedItems.size(); i++) {
                    int extItem = sortedItems.get(i);
                    UtilityProbabilityList extList = singleItemLists.get(extItem);
                    if (extList == null) continue;

                    UtilityProbabilityList joined = joiner.join(node.list, extList, extItem, currentThreshold);
                    if (joined == null || joined.entryCount == 0) continue;

                    // Multi-tier pruning
                    if (joined.existentialProbability < minProbability - EPSILON) continue;
                    if (ptwuPruningEnabled && joined.ptwu < currentThreshold - EPSILON) continue;
                    if (joined.positiveUpperBound < currentThreshold - EPSILON) continue;

                    if (joined.expectedUtility >= currentThreshold - EPSILON) {
                        collector.tryCollect(joined);
                        currentThreshold = collector.admissionThreshold;
                    }

                    nextLevel.add(new SearchNode(joined, i + 1));
                }
            }

            // BEAM: keep only top-beamWidth candidates by PUB descending
            if (nextLevel.size() > beamWidth) {
                nextLevel.sort(Comparator.comparingDouble(
                    (SearchNode n) -> n.list.positiveUpperBound).reversed());
                currentLevel = nextLevel.subList(0, beamWidth);
            } else {
                currentLevel = nextLevel;
            }
        }
    }
}
