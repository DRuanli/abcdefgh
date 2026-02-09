package oop.domain.model;

import java.util.*;

/**
 * Immutable representation of a single transaction in an uncertain database.
 *
 * <p>In the Probabilistic Top-K High-Utility Itemset Mining (PTK-HUIM) model,
 * each transaction {@code T} is drawn from an uncertain database {@code D} where
 * every item {@code i ∈ T} appears with existential probability {@code P(i, T) ∈ [0, 1]}.
 * Items within the same transaction are assumed to be <em>existentially independent</em>,
 * meaning that the joint probability of any subset {@code X ⊆ T} is:
 * <pre>  P(X, T) = Π_{i ∈ X} P(i, T)</pre>
 *
 * <p><b>Fields:</b>
 * <ul>
 *   <li>{@code transactionId} — unique identifier assigned sequentially during parsing.</li>
 *   <li>{@code itemQuantities} — q(i, T) ∈ ℕ₊ for each item {@code i ∈ T}.</li>
 *   <li>{@code itemProbabilities} — P(i, T) ∈ [0, 1] for each item {@code i ∈ T}.</li>
 * </ul>
 *
 * <p><b>Utility:</b> the transaction-level utility of item {@code i} is:
 * <pre>  u(i, T) = profit(i) × q(i, T)</pre>
 * and for an itemset {@code X ⊆ T}:
 * <pre>  u(X, T) = Σ_{i ∈ X} u(i, T)</pre>
 *
 * <p>Negative profit items are permitted. Negative utilities reduce the itemset's
 * expected utility but are included exactly in the EU computation.
 *
 * <p><b>Immutability:</b> both maps are defensively copied and wrapped in
 * unmodifiable views on construction, enabling safe sharing across threads
 * during Phase 1 (parallel database scan) and Phase 2 (parallel UPU-List construction).
 */
public final class Transaction {

    private final int transactionId;
    private final Map<Integer, Integer> itemQuantities;
    private final Map<Integer, Double> itemProbabilities;

    /**
     * Constructs a transaction from validated item-quantity and item-probability maps.
     *
     * <p>Both maps are defensively copied; callers may freely modify their maps after
     * construction without affecting this object.
     *
     * @param transactionId       unique 1-based transaction identifier
     * @param itemQuantities      map from item ID to purchase quantity; values must be positive
     * @param itemProbabilities   map from item ID to occurrence probability; values in [0, 1]
     * @throws IllegalArgumentException if the transaction is empty, item sets differ between
     *                                  maps, any probability is outside [0, 1], or any quantity
     *                                  is non-positive
     */
    public Transaction(int transactionId,
                      Map<Integer, Integer> itemQuantities,
                      Map<Integer, Double> itemProbabilities) {
        this.transactionId = transactionId;
        this.itemQuantities = Collections.unmodifiableMap(new HashMap<>(itemQuantities));
        this.itemProbabilities = Collections.unmodifiableMap(new HashMap<>(itemProbabilities));
        validate();
    }

    private void validate() {
        if (itemQuantities.isEmpty()) {
            throw new IllegalArgumentException("Transaction cannot be empty");
        }

        if (!itemQuantities.keySet().equals(itemProbabilities.keySet())) {
            throw new IllegalArgumentException(
                "Item sets must match between quantities and probabilities");
        }

        for (Map.Entry<Integer, Double> entry : itemProbabilities.entrySet()) {
            double prob = entry.getValue();
            if (prob < 0.0 || prob > 1.0) {
                throw new IllegalArgumentException(
                    "Invalid probability " + prob + " for item " + entry.getKey());
            }
        }

        for (Map.Entry<Integer, Integer> entry : itemQuantities.entrySet()) {
            if (entry.getValue() <= 0) {
                throw new IllegalArgumentException(
                    "Invalid quantity " + entry.getValue() + " for item " + entry.getKey());
            }
        }
    }

    /**
     * Returns the unique transaction identifier.
     *
     * @return 1-based sequential transaction ID
     */
    public int getTransactionId() {
        return transactionId;
    }

    /**
     * Returns the set of item IDs present in this transaction.
     *
     * @return unmodifiable view of the item ID set
     */
    public Set<Integer> getItems() {
        return itemQuantities.keySet();
    }

    /**
     * Returns the quantity of an item in this transaction.
     *
     * @param item item ID
     * @return q(item, T) if present, 0 otherwise
     */
    public int getQuantity(int item) {
        return itemQuantities.getOrDefault(item, 0);
    }

    /**
     * Returns the occurrence probability of an item in this transaction.
     *
     * @param item item ID
     * @return P(item, T) ∈ [0, 1] if present, 0.0 otherwise
     */
    public double getProbability(int item) {
        return itemProbabilities.getOrDefault(item, 0.0);
    }

    /**
     * Checks whether an item appears in this transaction.
     *
     * @param item item ID
     * @return {@code true} if the item is in this transaction
     */
    public boolean containsItem(int item) {
        return itemQuantities.containsKey(item);
    }

    @Override
    public String toString() {
        return "Transaction{id=" + transactionId + ", items=" + itemQuantities.size() + "}";
    }
}
