package oop.domain.collection;

import oop.domain.engine.PatternCollector;
import oop.domain.model.HighUtilityPattern;
import oop.domain.model.UtilityProbabilityList;

import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

import static oop.infrastructure.util.NumericalConstants.EPSILON;

/**
 * Thread-safe Top-K pattern collector using a min-heap with lock-based mutation.
 *
 * <p>Maintains the Top-K patterns ordered by Expected Utility (EU) descending.
 * Internally uses a <em>min-heap</em> (so the weakest pattern is at the root for
 * O(log k) eviction) implemented via {@link TreeSet}, plus a {@link HashMap} index
 * on itemset identity for O(1) update detection.
 *
 * <h3>Two-map design</h3>
 * {@link HighUtilityPattern#compareTo} orders by EU (ascending) while
 * {@link HighUtilityPattern#equals} is defined by itemset identity only.
 * This {@code compareTo}/{@code equals} asymmetry would violate {@link TreeSet}'s
 * contract if the same itemset appears twice with different EUs.  The second
 * {@code patternIndex} ({@link HashMap}) detects existing itemsets under the lock
 * and updates them in place (remove old, add updated), keeping both structures consistent.
 *
 * <h3>Concurrency design</h3>
 * <ul>
 *   <li>{@code admissionThreshold} is {@code volatile}: engine threads can read it
 *       lock-free for a fast-path rejection test before acquiring the lock.</li>
 *   <li>All mutations (add, evict, update) are guarded by {@code ReentrantLock}.</li>
 *   <li>A double-checked pattern (fast-path + re-check under lock) avoids unnecessary
 *       contention when the heap is full and the candidate is clearly below threshold.</li>
 * </ul>
 *
 * @see oop.domain.model.HighUtilityPattern
 */
public final class TopKPatternCollector implements PatternCollector {

    private final int capacity;
    private final TreeSet<HighUtilityPattern> patternHeap;
    private final Map<Set<Integer>, HighUtilityPattern> patternIndex;
    private final ReentrantLock lock = new ReentrantLock();

    /**
     * Volatile admission threshold: minimum EU in the current Top-K collection.
     * Zero until the heap reaches capacity.
     * Read lock-free by engine threads for fast-path rejection; updated under lock.
     */
    public volatile double admissionThreshold = 0.0;

    /**
     * Constructs a Top-K collector with the specified capacity.
     *
     * @param k maximum number of patterns to retain
     */
    public TopKPatternCollector(int k) {
        this.capacity = k;
        this.patternHeap = new TreeSet<>();
        this.patternIndex = new HashMap<>();
    }

    /**
     * Attempts to admit a candidate pattern from its UPU-List.
     *
     * <p>Fast-path (lock-free): if the heap is full and {@code EU < admissionThreshold - ε},
     * the candidate is rejected immediately without acquiring the lock.
     *
     * <p>Under the lock:
     * <ol>
     *   <li>Re-check threshold (eliminates TOCTOU race).</li>
     *   <li>If the same itemset is already present with lower EU, update it.</li>
     *   <li>Otherwise add the new pattern and evict the weakest if over capacity.</li>
     * </ol>
     *
     * @param candidate UPU-List of the candidate pattern
     * @return {@code true} if the pattern was admitted or its EU was updated
     */
    @Override
    public boolean tryCollect(UtilityProbabilityList candidate) {
        double eu = candidate.expectedUtility;
        double ep = candidate.existentialProbability;

        // Fast path: lock-free threshold check
        if (patternHeap.size() >= capacity && eu < admissionThreshold - EPSILON) {
            return false;
        }

        lock.lock();
        try {
            // Re-check under lock to eliminate TOCTOU race
            if (patternHeap.size() >= capacity && eu < admissionThreshold - EPSILON) {
                return false;
            }

            Set<Integer> itemset = candidate.itemset;
            HighUtilityPattern existing = patternIndex.get(itemset);

            if (existing != null) {
                // Same itemset already collected — update if EU improved
                if (eu > existing.expectedUtility + EPSILON) {
                    patternHeap.remove(existing);
                    HighUtilityPattern updated = new HighUtilityPattern(itemset, eu, ep);
                    patternHeap.add(updated);
                    patternIndex.put(itemset, updated);
                    updateThreshold();
                    return true;
                }
                return false;
            }

            // New pattern
            HighUtilityPattern newPattern = new HighUtilityPattern(itemset, eu, ep);
            patternHeap.add(newPattern);
            patternIndex.put(itemset, newPattern);

            // Evict weakest if over capacity
            while (patternHeap.size() > capacity) {
                HighUtilityPattern weakest = patternHeap.pollFirst();
                patternIndex.remove(weakest.items);
            }

            updateThreshold();
            return true;
        } finally {
            lock.unlock();
        }
    }

    private void updateThreshold() {
        if (patternHeap.size() >= capacity && !patternHeap.isEmpty()) {
            admissionThreshold = patternHeap.first().expectedUtility;
        } else {
            admissionThreshold = 0.0;
        }
    }

    /**
     * Returns the current admission threshold (minimum EU in the Top-K set).
     *
     * @return admission threshold; 0.0 until capacity is reached
     */
    @Override
    public double getCurrentThreshold() {
        return admissionThreshold;
    }

    /**
     * Returns all collected patterns in descending EU order.
     *
     * @return a snapshot list of Top-K patterns, highest EU first
     */
    @Override
    public List<HighUtilityPattern> getCollectedPatterns() {
        lock.lock();
        try {
            return new ArrayList<>(patternHeap.descendingSet());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the maximum number of patterns retained.
     *
     * @return k
     */
    @Override
    public int getCapacity() {
        return capacity;
    }

    /**
     * Checks whether the collection has reached capacity.
     *
     * @return {@code true} if {@code size() == k}
     */
    @Override
    public boolean isFull() {
        return patternHeap.size() >= capacity;
    }
}
