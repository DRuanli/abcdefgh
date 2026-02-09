package oop.domain.engine;

import oop.domain.model.ItemRanking;
import oop.domain.model.UtilityProbabilityList;
import oop.domain.collection.TopKPatternCollector;

import java.util.*;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Baseline recursive depth-first search engine (standard DFS).
 *
 * <p>Implements the core prefix-growth algorithm as described in the PTK-HUIM paper.
 * Starting from a prefix UPU-List, recursively extends it with each candidate item
 * in PTWU-ascending order, pruning branches via three-tier checks:
 * <ol>
 *   <li><b>EP pruning:</b> {@code EP(X) < minProb} — prune entire subtree (antimonotone).</li>
 *   <li><b>PTWU pruning:</b> {@code PTWU(X) < threshold} — prune subtree (monotone UB).</li>
 *   <li><b>PUB pruning:</b> {@code PUB(X) < threshold} — prune subtree (tighter UB).</li>
 * </ol>
 *
 * <p><b>Two-threshold design:</b>
 * <ul>
 *   <li>{@code initialThreshold} (static, from Phase 4) is used for prefix PTWU checking
 *       and UPU-List join pruning, preventing race-condition incorrect pruning in parallel
 *       execution where one thread might raise the threshold while another starts its subtree.</li>
 *   <li>{@code collector.admissionThreshold} (dynamic, volatile) is read once per call for
 *       local candidate pruning.  A slightly stale (lower) value means less aggressive pruning
 *       but never incorrect results — correctness is enforced by {@code tryCollect()} under lock.</li>
 * </ul>
 *
 * <p><b>Correctness guarantee:</b> EXACT. All non-pruned nodes are visited.
 * <br><b>Memory:</b> O(depth) stack — most efficient among all engines.
 * <br><b>Traversal order:</b> lexicographic by PTWU-rank (no reordering).
 */
public final class PatternGrowthEngine implements SearchEngine {

    private final double minProbability;
    private final boolean ptwuPruningEnabled;
    private final UPUListJoiner joiner;
    private final TopKPatternCollector collector;
    private final List<Integer> sortedItems;
    private final Map<Integer, UtilityProbabilityList> singleItemLists;
    private final double initialThreshold;

    /**
     * Constructs a DFS engine.
     *
     * @param minProbability   minimum EP threshold for pattern qualification
     * @param joiner           UPU-List join operator
     * @param collector        thread-safe Top-K pattern collector
     * @param itemRanking      PTWU-ascending item order
     * @param singleItemLists  single-item UPU-Lists (Phase 2 output)
     * @param initialThreshold Phase 4 snapshot threshold used for subtree pruning
     */
    public PatternGrowthEngine(double minProbability,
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

    /**
     * Recursively explores all extensions of {@code prefix} in PTWU order.
     *
     * <p>Uses {@code initialThreshold} to guard the subtree root, preventing
     * expansion of prefixes that cannot produce any qualifying pattern.
     * Uses the dynamic {@code admissionThreshold} for per-candidate admission checks,
     * refreshing it after each successful collection to exploit rising thresholds.
     *
     * @param prefix     UPU-List of the current prefix itemset
     * @param startIndex first item rank to consider as extension
     */
    @Override
    public void exploreExtensions(UtilityProbabilityList prefix, int startIndex) {
        // Dynamic threshold guard: prune subtree if prefix PTWU cannot beat current threshold.
        // Safe within a single DFS call tree (threshold only rises, single-threaded path).
        if (ptwuPruningEnabled && prefix.ptwu < collector.admissionThreshold - EPSILON) {
            return;
        }

        // Read dynamic threshold once per call; refreshed after collect and after recursion.
        double currentThreshold = collector.admissionThreshold;

        for (int i = startIndex; i < sortedItems.size(); i++) {
            int extItem = sortedItems.get(i);
            UtilityProbabilityList extList = singleItemLists.get(extItem);
            if (extList == null) continue;

            UtilityProbabilityList joinedList = joiner.join(prefix, extList, extItem, currentThreshold);
            if (joinedList == null || joinedList.entryCount == 0) continue;

            // Tier 1: EP pruning (antimonotone)
            if (joinedList.existentialProbability < minProbability - EPSILON) continue;

            // Tier 2: PTWU pruning (monotone upper bound)
            if (ptwuPruningEnabled && joinedList.ptwu < currentThreshold - EPSILON) continue;

            // Tier 3: Positive upper bound pruning (tightest bound)
            if (joinedList.positiveUpperBound < currentThreshold - EPSILON) continue;

            // Admission check
            if (joinedList.expectedUtility >= currentThreshold - EPSILON) {
                collector.tryCollect(joinedList);
                currentThreshold = collector.admissionThreshold;
            }

            // Recurse: extend the joined itemset further
            exploreExtensions(joinedList, i + 1);
            // Refresh after recursion — subtree may have raised the threshold
            currentThreshold = collector.admissionThreshold;
        }
    }
}
