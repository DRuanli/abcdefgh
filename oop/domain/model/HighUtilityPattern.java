package oop.domain.model;

import java.util.*;

/**
 * Immutable value object representing a discovered high-utility itemset pattern.
 *
 * <p>A <em>High-Utility Pattern</em> (HUP) is an itemset {@code X} whose
 * database-level statistics meet the user-specified thresholds:
 * <ul>
 *   <li><b>Expected Utility (EU):</b>
 *       <pre>  EU(X) = Σ_{T: X ⊆ T} P(X, T) × u(X, T)</pre>
 *       where {@code P(X, T) = Π_{i ∈ X} P(i, T)} (independent item probabilities)
 *       and {@code u(X, T) = Σ_{i ∈ X} profit(i) × q(i, T)}. This is the
 *       <em>primary ranking criterion</em> for the top-k collection.</li>
 *   <li><b>Existential Probability (EP):</b>
 *       <pre>  EP(X) = 1 − Π_{T: X ⊆ T} (1 − P(X, T))</pre>
 *       the probability that {@code X} appears in <em>at least one</em> transaction.
 *       Must be ≥ {@code minProbability} for the pattern to qualify.</li>
 * </ul>
 *
 * <p><b>Ordering contract:</b> {@link #compareTo} sorts by EU <em>ascending</em>
 * (smallest first), making {@code HighUtilityPattern} usable as a min-heap element
 * inside {@link oop.domain.collection.TopKPatternCollector}.  When two patterns have
 * equal EU, a secondary size-then-lexicographic comparison breaks ties to satisfy
 * the {@link Comparable} contract, even though this secondary order has no algorithmic
 * significance.
 *
 * <p><b>{@code equals}/{@code hashCode}:</b> identity is determined by the itemset
 * ({@code items}) alone, not by EU or EP.  This means two patterns with the same
 * itemset but different EU values are considered equal — intentional, as EU can be
 * updated if a higher value is found.  The two-map design in
 * {@link oop.domain.collection.TopKPatternCollector} (TreeSet + HashMap) handles this
 * correctly by updating the pattern under lock rather than duplicating it.
 *
 * <p><b>Performance note:</b> {@code items} is directly assigned without defensive
 * copy because the caller ({@code TopKPatternCollector.tryCollect}) passes a freshly
 * constructed set that is never modified after this point.
 */
public final class HighUtilityPattern implements Comparable<HighUtilityPattern> {

    /** The itemset: set of item IDs comprising this pattern. */
    public final Set<Integer> items;

    /** EU(X): probability-weighted sum of utilities across the database. */
    public final double expectedUtility;

    /** EP(X): probability of appearing in at least one transaction. */
    public final double existentialProbability;

    /**
     * Constructs a high-utility pattern.
     *
     * <p>The {@code items} reference is retained directly (no defensive copy)
     * for performance; callers must ensure the set is not subsequently modified.
     *
     * @param items                  non-null, non-empty set of item IDs
     * @param expectedUtility        EU(X) ∈ ℝ (may be negative if loss items dominate)
     * @param existentialProbability EP(X) ∈ [0, 1]
     * @throws IllegalArgumentException if {@code items} is null or empty, or if
     *                                  {@code existentialProbability} is outside [0, 1]
     */
    public HighUtilityPattern(Set<Integer> items, double expectedUtility,
                             double existentialProbability) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("Pattern items cannot be empty");
        }
        if (existentialProbability < 0.0 || existentialProbability > 1.0) {
            throw new IllegalArgumentException(
                "Invalid existential probability: " + existentialProbability);
        }
        this.items = items;
        this.expectedUtility = expectedUtility;
        this.existentialProbability = existentialProbability;
    }

    /**
     * Returns the itemset.
     *
     * @return set of item IDs
     */
    public Set<Integer> getItems() {
        return items;
    }

    /**
     * Returns the expected utility.
     *
     * @return EU(X)
     */
    public double getExpectedUtility() {
        return expectedUtility;
    }

    /**
     * Returns the existential probability.
     *
     * @return EP(X) ∈ [0, 1]
     */
    public double getExistentialProbability() {
        return existentialProbability;
    }

    /**
     * Compares by EU <em>ascending</em> (min-heap order), with size-then-lexicographic
     * tiebreaking for total-order consistency with {@code equals}.
     *
     * @param other other pattern
     * @return negative if this has smaller EU; positive if larger; 0 if tie-broken equal
     */
    @Override
    public int compareTo(HighUtilityPattern other) {
        int euCmp = Double.compare(this.expectedUtility, other.expectedUtility);
        if (euCmp != 0) return euCmp;

        if (this.items.size() != other.items.size()) {
            return Integer.compare(this.items.size(), other.items.size());
        }

        List<Integer> listA = new ArrayList<>(this.items);
        List<Integer> listB = new ArrayList<>(other.items);
        Collections.sort(listA);
        Collections.sort(listB);

        for (int i = 0; i < listA.size(); i++) {
            int cmp = Integer.compare(listA.get(i), listB.get(i));
            if (cmp != 0) return cmp;
        }
        return 0;
    }

    /**
     * Equality is based solely on the itemset identity (not EU or EP).
     *
     * @param obj the other object
     * @return {@code true} if both patterns represent the same itemset
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof HighUtilityPattern)) return false;
        return items.equals(((HighUtilityPattern) obj).items);
    }

    @Override
    public int hashCode() {
        return items.hashCode();
    }

    @Override
    public String toString() {
        return String.format("Pattern{items=%s, EU=%.4f, EP=%.6f}",
                           items, expectedUtility, existentialProbability);
    }
}
