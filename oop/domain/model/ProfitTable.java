package oop.domain.model;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Immutable profit-per-item lookup table used throughout the mining pipeline.
 *
 * <p>The profit value {@code profit(i)} associated with each item {@code i} is the
 * domain-specific unit value (revenue, gain, or loss) assigned to one unit of item {@code i}.
 * <b>Negative profits are explicitly supported</b> to model cost or loss items:
 * the Mushroom dataset, for example, contains 26 items with profits as low as −47.45.
 *
 * <p><b>Role in the algorithm:</b>
 * <ul>
 *   <li><em>PTWU computation (Phase 1):</em> only positive-profit items contribute to the
 *       Positive Transaction-Weighted Utility (PTWU), which is the upper bound used for
 *       pruning. Items with negative profit are excluded from PTWU to keep the bound valid.</li>
 *   <li><em>Utility computation (Phase 2):</em> utility {@code u(i, T) = profit(i) × q(i, T)}
 *       includes negative values exactly.</li>
 *   <li><em>Suffix sums (Phase 2):</em> only positive-utility contributions are accumulated
 *       in the remaining-utility suffix sum, which forms the Positive Upper Bound (PUB).</li>
 * </ul>
 *
 * <p><b>Immutability:</b> the profit map is defensively copied on construction and exposed
 * only through read-only views, enabling safe concurrent access during parallel phases.
 */
public final class ProfitTable {

    private final Map<Integer, Double> profits;
    private final Set<Integer> positiveItems;
    private final Set<Integer> negativeItems;

    /**
     * Constructs a profit table from an arbitrary item → profit mapping.
     *
     * <p>The input map is defensively copied; callers may modify their map freely after
     * construction. Positive and negative item sets are eagerly computed and cached.
     *
     * @param profits map from item ID to profit value (may be negative, zero, or positive)
     */
    public ProfitTable(Map<Integer, Double> profits) {
        this.profits = Collections.unmodifiableMap(new HashMap<>(profits));
        this.positiveItems = computePositiveItems();
        this.negativeItems = computeNegativeItems();
    }

    private Set<Integer> computePositiveItems() {
        return profits.entrySet().stream()
            .filter(e -> e.getValue() > 0)
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
    }

    private Set<Integer> computeNegativeItems() {
        return profits.entrySet().stream()
            .filter(e -> e.getValue() < 0)
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
    }

    /**
     * Returns the profit of an item.
     *
     * @param item item ID
     * @return {@code profit(item)}, or 0.0 if the item is not in the table
     */
    public double getProfit(int item) {
        return profits.getOrDefault(item, 0.0);
    }

    /**
     * Checks whether an item has strictly positive profit.
     *
     * <p>Only positive-profit items contribute to PTWU and suffix sums.
     *
     * @param item item ID
     * @return {@code true} if {@code profit(item) > 0}
     */
    public boolean hasPositiveProfit(int item) {
        return positiveItems.contains(item);
    }

    /**
     * Checks whether an item has strictly negative profit.
     *
     * @param item item ID
     * @return {@code true} if {@code profit(item) < 0}
     */
    public boolean hasNegativeProfit(int item) {
        return negativeItems.contains(item);
    }

    /**
     * Returns the complete set of item IDs in this profit table.
     *
     * @return unmodifiable set of all known item IDs
     */
    public Set<Integer> getAllItems() {
        return profits.keySet();
    }

    /**
     * Returns the set of items with strictly positive profit.
     *
     * @return unmodifiable set of positive-profit item IDs
     */
    public Set<Integer> getPositiveItems() {
        return Collections.unmodifiableSet(positiveItems);
    }

    /**
     * Computes the utility contribution of an item in a transaction.
     *
     * <pre>  u(item, T) = profit(item) × quantity</pre>
     *
     * @param item     item ID
     * @param quantity purchase quantity q(item, T)
     * @return utility value (may be negative if profit is negative)
     */
    public double computeUtility(int item, int quantity) {
        return getProfit(item) * quantity;
    }

    /**
     * Returns the number of items in the profit table.
     *
     * @return total item count
     */
    public int size() {
        return profits.size();
    }
}
