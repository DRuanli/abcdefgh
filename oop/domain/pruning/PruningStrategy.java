package oop.domain.pruning;

import oop.domain.model.UtilityProbabilityList;

/**
 * Strategy interface for itemset pruning decisions.
 *
 * <p>Pruning strategies implement the <em>Strategy</em> pattern to allow
 * different pruning criteria to be composed and applied uniformly.
 * Each strategy operates on a candidate UPU-List and decides whether
 * the entire subtree rooted at that candidate can be safely discarded.
 *
 * <p>The three tiers applied in sequence by {@link CompositePruningStrategy}:
 * <ol>
 *   <li>{@link ExistentialProbabilityPruner} — antimonotone EP bound.</li>
 *   <li>{@link PTWUPruner} — monotone PTWU upper bound.</li>
 *   <li>{@link PositiveUpperBoundPruner} — tightest transaction-based bound.</li>
 * </ol>
 *
 * <p>All pruning is based on the <em>monotone</em> property: if an itemset X
 * is pruned, all supersets of X are also pruned (for PTWU and PUB), or on the
 * <em>antimonotone</em> property: if EP(X) &lt; minProb, then EP(X ∪ {j}) ≤ EP(X) &lt; minProb
 * (since adding more items can only reduce or maintain EP).
 *
 * @see CompositePruningStrategy
 */
public interface PruningStrategy {

    /**
     * Determines whether the candidate and its entire subtree should be pruned.
     *
     * @param candidate        UPU-List of the candidate itemset
     * @param currentThreshold current admission threshold from the Top-K collector
     * @return {@code true} if the candidate (and all its extensions) can be safely discarded
     */
    boolean shouldPrune(UtilityProbabilityList candidate, double currentThreshold);

    /**
     * Returns a human-readable name for this pruning strategy.
     *
     * <p>Used in debug/logging output.
     *
     * @return strategy name
     */
    String getStrategyName();
}
