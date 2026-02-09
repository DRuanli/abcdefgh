package oop.domain.model;

import java.util.*;
import java.util.stream.Collectors;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Immutable total order over items by Positive Transaction-Weighted Utility (PTWU).
 *
 * <p>The ranking imposes the <em>canonical enumeration order</em> required for
 * correctness of the prefix-growth mining algorithm:
 * <blockquote>
 * Items are ordered by PTWU <em>ascending</em> (lower bound first).
 * An itemset {@code X} is extended only by items with higher rank (i.e., higher PTWU),
 * guaranteeing that every combination is generated exactly once.
 * </blockquote>
 *
 * <p><b>Why ascending PTWU?</b>  PTWU is a monotone upper bound:
 * {@code PTWU(X ∪ {j}) ≤ min(PTWU(X), PTWU({j}))} holds because the
 * joined PTWU equals the minimum of the two prefix PTWUs (see
 * {@link oop.domain.engine.UPUListJoiner}).  Sorting ascending means
 * the most constrained (lowest-bound) items are used as prefixes first,
 * enabling early pruning when the threshold is raised by larger itemsets.
 *
 * <p><b>Tiebreaking:</b> when two items have identical PTWU (within floating-point
 * tolerance), they are ordered by item ID ascending to guarantee a deterministic,
 * reproducible rank across JVM runs and parallel splits.
 *
 * <p><b>Parallel safety:</b> the ranking is immutable after construction and may
 * be shared freely across ForkJoin threads during Phase 5.
 */
public final class ItemRanking {

    private final List<Integer> sortedItems;
    private final Map<Integer, Integer> ranks;
    private final double[] ptwuValues;

    private ItemRanking(List<Integer> sortedItems, Map<Integer, Double> ptwuMap) {
        this.sortedItems = Collections.unmodifiableList(new ArrayList<>(sortedItems));
        this.ranks = computeRanks();
        this.ptwuValues = buildPTWUArray(ptwuMap);
    }

    /**
     * Constructs an {@code ItemRanking} from a PTWU map and a set of valid items.
     *
     * <p>Only items present in {@code validItems} are included in the ranking
     * (items filtered out in Phase 1 by the EP threshold are excluded).
     *
     * @param ptwuMap    map from item ID to PTWU value (computed in Phase 1)
     * @param validItems subset of item IDs that pass the minimum EP threshold
     * @return {@code ItemRanking} with items sorted by PTWU ascending, ties broken by item ID
     */
    public static ItemRanking fromPTWUMap(Map<Integer, Double> ptwuMap,
                                         Set<Integer> validItems) {
        List<Integer> sorted = validItems.stream()
            .sorted((a, b) -> {
                double ptwuA = ptwuMap.getOrDefault(a, 0.0);
                double ptwuB = ptwuMap.getOrDefault(b, 0.0);
                int c = Double.compare(ptwuA, ptwuB);
                return (c != 0) ? c : Integer.compare(a, b);
            })
            .collect(Collectors.toList());
        return new ItemRanking(sorted, ptwuMap);
    }

    private Map<Integer, Integer> computeRanks() {
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < sortedItems.size(); i++) {
            map.put(sortedItems.get(i), i);
        }
        return Collections.unmodifiableMap(map);
    }

    private double[] buildPTWUArray(Map<Integer, Double> ptwuMap) {
        double[] arr = new double[sortedItems.size()];
        for (int i = 0; i < sortedItems.size(); i++) {
            arr[i] = ptwuMap.get(sortedItems.get(i));
        }
        return arr;
    }

    /**
     * Returns the 0-based rank of an item.
     *
     * <p>Rank 0 corresponds to the item with the smallest PTWU.
     * Only valid items (those returned by {@link #getSortedItems()}) have a rank.
     *
     * @param item item ID
     * @return 0-based rank, or −1 if the item is not in the ranking
     */
    public int getRank(int item) {
        return ranks.getOrDefault(item, -1);
    }

    /**
     * Returns all ranked items in PTWU-ascending order.
     *
     * <p>This list defines the canonical extension order: when building an itemset
     * from prefix with rank {@code r}, only items at positions {@code > r} are
     * considered as extensions.
     *
     * @return unmodifiable list of item IDs sorted by PTWU ascending
     */
    public List<Integer> getSortedItems() {
        return sortedItems;
    }

    /**
     * Returns the PTWU value associated with an item.
     *
     * @param item item ID
     * @return PTWU value, or 0.0 if the item is not ranked
     */
    public double getPTWU(int item) {
        int rank = getRank(item);
        return (rank >= 0) ? ptwuValues[rank] : 0.0;
    }

    /**
     * Binary-searches the PTWU array for the first index whose PTWU ≥ threshold.
     *
     * <p>Used in Phase 5 to compute {@code globalCutoff}: since items below the
     * initial threshold can never form a valid extension (their PTWU is too low),
     * all search engines start extensions at or beyond this cutoff.
     *
     * @param threshold minimum PTWU value (typically the initial mining threshold)
     * @return first 0-based index with PTWU ≥ threshold, or {@code size()} if none
     */
    public int findFirstIndexAboveThreshold(double threshold) {
        int lo = 0, hi = ptwuValues.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ptwuValues[mid] < threshold - EPSILON) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /**
     * Returns the number of ranked items.
     *
     * @return count of valid, ranked items
     */
    public int size() {
        return sortedItems.size();
    }
}
