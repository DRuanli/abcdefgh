package oop.domain.pruning;

import oop.domain.model.UtilityProbabilityList;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Tier-1 pruning strategy based on Existential Probability (EP).
 *
 * <p>A pattern {@code X} survives in the collection only if its existential probability
 * exceeds the user-supplied minimum:
 * <pre>
 *   EP(X) = 1 − ∏_{T ∋ X} (1 − P(X, T)) ≥ minProbability
 * </pre>
 *
 * <p><b>Antimonotone property:</b> For any superset {@code X ⊇ Y},
 * {@code EP(X) ≤ EP(Y)}, because adding items can only make it harder for
 * the combined event to exist.  Therefore if {@code EP(X) < minProbability},
 * no extension of {@code X} can satisfy the constraint and the entire
 * subtree rooted at {@code X} may be pruned.
 *
 * <p>This is the cheapest pruning tier (single field comparison) and is
 * applied first in the {@link CompositePruningStrategy} pipeline.
 *
 * @see CompositePruningStrategy
 * @see PTWUPruner
 */
public final class ExistentialProbabilityPruner implements PruningStrategy {

    /**
     * Minimum allowed existential probability for a pattern to be retained.
     * Patterns with {@code EP(X) < minProbability − ε} are pruned.
     */
    private final double minProbability;

    /**
     * Constructs an EP pruner with the specified minimum probability threshold.
     *
     * @param minProbability minimum existential probability in {@code [0, 1]}
     */
    public ExistentialProbabilityPruner(double minProbability) {
        this.minProbability = minProbability;
    }

    /**
     * Returns {@code true} if the candidate's EP falls below {@code minProbability}.
     *
     * <p>Epsilon tolerance prevents spurious pruning due to floating-point rounding
     * at the boundary: {@code EP(X) < minProbability − ε}.
     *
     * @param candidate       UPU-List of the candidate pattern
     * @param currentThreshold dynamic admission threshold (unused by EP pruning)
     * @return {@code true} if the subtree should be pruned
     */
    @Override
    public boolean shouldPrune(UtilityProbabilityList candidate, double currentThreshold) {
        double ep = candidate.getExistentialProbability();
        return ep < minProbability - EPSILON;
    }

    /** {@inheritDoc} */
    @Override
    public String getStrategyName() {
        return "EP-Pruner(minProb=" + minProbability + ")";
    }
}
