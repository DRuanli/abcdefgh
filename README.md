# PTKHUIMiner

## Probabilistic Top-K High-Utility Itemset Mining from Uncertain Databases with Positive and Negative Utilities

**Authors:** Vo Gia Huy, Le Dang Nguyen
**Advisor:** Prof. Nguyen Chi Thien
**Language:** Java 22
**Target Publication:** PLOS ONE

---

## Table of Contents

1. [Problem Statement](#1-problem-statement)
2. [Formal Definitions](#2-formal-definitions)
3. [Algorithm Overview](#3-algorithm-overview)
4. [Core Data Structures](#4-core-data-structures)
5. [Pruning Framework](#5-pruning-framework)
6. [Search Strategies](#6-search-strategies)
7. [Parallel Mining Architecture](#7-parallel-mining-architecture)
8. [Handling Positive and Negative Utilities](#8-handling-positive-and-negative-utilities)
9. [Numerical Stability](#9-numerical-stability)
10. [Build and Run](#10-build-and-run)
11. [Input / Output Format](#11-input--output-format)
12. [Project Structure](#12-project-structure)
13. [Datasets](#13-datasets)
14. [Complexity Analysis](#14-complexity-analysis)
15. [Known Limitations](#15-known-limitations)
16. [References](#16-references)

---

## 1. Problem Statement

Given an uncertain transaction database **D** where each item carries an existential
probability, an external utility (profit) table where profits can be **positive or negative**,
a target count **k**, and a minimum probability threshold **τ**, find the **k** itemsets
with the highest Expected Utility (EU) whose Existential Probability (EP) is at or above **τ**.

This differs from classical high-utility itemset mining (HUIM) in three critical ways:

| Classical HUIM | PTKHUIMiner |
|---|---|
| Certain databases (each item is either present or absent) | Uncertain databases: each item has an independent probability of existence |
| Requires a user-supplied minimum utility threshold (`minsup`) | Parameter-free Top-K: no `minsup`; the threshold is discovered dynamically |
| Typically assumes non-negative utilities | Supports both positive and negative item utilities |

---

## 2. Formal Definitions

### 2.1 Uncertain Transaction Database

A database **D = {T₁, T₂, …, Tₙ}**. Each transaction T is a set of triples:

```
T = { (i, q, p) | i = item id, q = quantity, p = P(i exists in T) }
```

Items within a transaction are assumed to be existentially independent.

### 2.2 External Utility Table

A function `profit : Item → ℝ` mapping each item to a real-valued unit profit (may be negative).
The utility of item **i** in transaction **T** is:

```
u(i, T) = profit(i) × quantity(i, T)
```

### 2.3 Itemset Probability (Transaction-Level)

Under the independence assumption, the probability that all items in **X** co-exist in **T**:

```
P(X, T) = ∏_{i ∈ X} P(i, T)
```

### 2.4 Expected Utility (EU)

The probability-weighted aggregate utility across the database — the primary ranking criterion:

```
EU(X) = Σ_{T ∋ X} P(X, T) × u(X, T)
```

where `u(X, T) = Σ_{i ∈ X} u(i, T)` is the total utility of X in transaction T.

### 2.5 Existential Probability (EP)

The probability that itemset X appears in at least one transaction:

```
EP(X) = 1 − ∏_{T ∋ X} (1 − P(X, T))
```

EP satisfies the **antimonotone** property: for any superset Y ⊇ X, EP(Y) ≤ EP(X).

### 2.6 Positive Transaction Utility and PTWU

```
PTU(T)   = Σ_{i ∈ T, profit(i) > 0} profit(i) × quantity(i, T)   [ignores negative-profit items]
PTWU(i)  = Σ_{T ∋ i} PTU(T)
```

PTWU provides a key upper bound: `EU(X) ≤ PTWU(i)` for any **i** in X.
For a joined itemset: `PTWU(X ∪ Y) ≤ min(PTWU(X), PTWU(Y))`.

### 2.7 Remaining Utility (ru)

For items within a transaction sorted by PTWU rank, the remaining utility after item X is:

```
ru(X, T) = Σ_{j ranked after X in T, profit(j) > 0} u(j, T)
```

### 2.8 Positive Upper Bound (PUB)

A tighter per-transaction bound that accounts for ru:

```
PUB(X) = Σ_{T ∋ X} P(X, T) × max(0, u(X, T) + ru(X, T))
```

### 2.9 Top-K Problem Definition

```
INPUT:  D (uncertain database), profit (utility table), k ∈ ℤ⁺, τ ∈ [0, 1]
OUTPUT: The k itemsets X₁, X₂, …, Xₖ such that:
          EP(Xᵢ) ≥ τ                 for all i
          EU(X₁) ≥ EU(X₂) ≥ … ≥ EU(Xₖ)
          No other qualifying itemset Y has EU(Y) > EU(Xₖ)
```

---

## 3. Algorithm Overview

PTKHUIMiner operates in five sequential phases. Phases 1–4 are preprocessing;
Phase 5 is the parallel mining core.

```
Phase 1: PREPROCESSING
    - Single scan of the database
    - Compute PTWU(i) for every item
    - Compute EP(i) for every item (log-space accumulation)
    - Filter items with EP(i) < τ

Phase 2: RANKING AND UPU-LIST CONSTRUCTION
    - Rank surviving items by PTWU ascending
    - For each transaction, sort items by rank, compute suffix sums
    - Build one UPU-List per item from collected entries

Phase 3: SINGLE-ITEM EVALUATION
    - Compute exact EU and EP for each 1-itemset
    - Admit qualifying patterns into the Top-K min-heap

Phase 4: THRESHOLD CAPTURE
    - Snapshot current Top-K minimum EU as `initialMiningThreshold`
    - This static value guards against cross-thread race conditions in Phase 5

Phase 5: PARALLEL PREFIX-GROWTH MINING
    - Partition item list into prefix subtrees
    - ForkJoin tasks mine each prefix subtree recursively (UPU-List joins)
    - Three-tier pruning applied at every extension node
    - Qualifying itemsets admitted into Top-K (thread-safe)
```

### 3.1 Why PTWU-Ascending Rank Order

Items are ranked from lowest to highest PTWU. An item can only extend patterns
containing items of lower rank. This means high-PTWU items appear as extensions of
low-PTWU prefixes, so high-EU patterns are discovered early, raising the dynamic
threshold quickly and enabling aggressive subtree pruning.

### 3.2 The Two-Threshold Strategy

A single shared threshold in a parallel setting creates a correctness hazard: Thread A
raises the threshold after discovering high-EU patterns, while Thread B uses the new
(too high) threshold to incorrectly prune its own prefix subtree.

The algorithm uses **two distinct thresholds**:

| Threshold | Used For | Rationale |
|---|---|---|
| `initialMiningThreshold` | Prefix PTWU pruning, extension candidate filtering | Captured once before Phase 5. Never over-prunes. |
| `admissionThreshold` (dynamic) | Joined itemset evaluation, Top-K admission | Safe: the joined itemset was fully computed within one thread. |

---

## 4. Core Data Structures

### 4.1 UtilityProbabilityList (UPU-List)

The central structure. Each UPU-List represents one itemset's projection onto the database,
stored as four parallel arrays indexed by transaction:

```
transactionIds[]      : sorted TIDs where the itemset appears
utilities[]           : u(X, T) — transaction utility
remainingUtilities[]  : ru(X, T) — upper bound on future extension utility
logProbabilities[]    : log P(X, T) — stored in log-space to prevent underflow
```

Pre-computed aggregates (built in a single pass at construction time):

| Aggregate | Formula | Use |
|---|---|---|
| `expectedUtility` | `Σ u[i] × exp(logProb[i])` | EU(X) — primary ranking criterion |
| `existentialProbability` | `1 − exp(Σ log(1 − P(X,T)))` | EP(X) — minimum probability filter |
| `positiveUpperBound` | `Σ P(X,T) × max(0, u(X,T) + ru(X,T))` | Upper bound on EU of any extension |
| `ptwu` | From preprocessing | Monotone upper bound for subtree pruning |

Design properties:

- **Immutable after construction** — safe to share across ForkJoin threads without locks.
- **Array-based** — cache-friendly; no per-entry object overhead.
- **TID-sorted** — enables O(n) two-pointer join of two lists.

### 4.2 UPU-List Join

To produce the UPU-List for itemset `X ∪ {j}` from the lists of X and {j}:

```
For each transaction T present in both lists (two-pointer merge):
    utility(X∪j, T)   = utility(X, T) + utility(j, T)
    remaining(X∪j, T) = min(remaining(X, T), remaining(j, T))
    logProb(X∪j, T)   = logProb(X, T) + logProb(j, T)

PTWU(X∪j) = min(PTWU(X), PTWU(j))
```

All operations are exact or valid upper bounds under PTWU-ascending rank ordering.

### 4.3 TopKPatternCollector

Thread-safe min-heap of size **k** implemented as a `TreeSet` (ordered by EU ascending)
backed by a `ReentrantLock`. A `volatile admissionThreshold` field holds the current
minimum EU in the heap, enabling **lock-free fast-path rejection** before acquiring the lock.

A `HashMap` index tracks existing itemsets so that if a pattern is rediscovered with
higher EU, the entry is updated in place (no duplicates).

---

## 5. Pruning Framework

Three pruning tiers are applied in ascending cost order. Short-circuit evaluation
stops at the first matched tier.

### Tier 1 — Existential Probability (Antimonotone)

```
IF EP(X) < τ − ε  THEN  prune entire subtree rooted at X
```

Because EP is antimonotone, all supersets also fail the threshold. Cheapest check (one field comparison).

### Tier 2 — PTWU (Monotone)

```
IF PTWU(X) < threshold − ε  THEN  prune entire subtree
```

Because `EU(Y) ≤ PTWU(X)` for any superset Y ⊇ X, no descendant can enter Top-K.

### Tier 3 — Positive Upper Bound (Tightest)

```
IF PUB(X) < threshold − ε  THEN  prune X and its extensions
```

PUB accounts for the actual transaction intersection and per-transaction remaining utility,
making it strictly tighter than PTWU at the cost of accessing the full UPU-List.

### Threshold Selection

| Pruning context | Threshold used | Why |
|---|---|---|
| Prefix PTWU check | `initialMiningThreshold` | Prevents cross-thread TOCTOU race |
| Extension candidate filter | `initialMiningThreshold` | Same |
| Joined itemset checks (PTWU, PUB) | dynamic `admissionThreshold` | Joined value is local to the thread |
| Top-K admission | dynamic `admissionThreshold` | Exact EU known at this point |

---

## 6. Search Strategies

Phase 5 supports nine search strategies, selectable via `--strategy`.

### Exact Strategies (guarantee true top-k)

| Strategy | Description |
|---|---|
| `DFS` *(default)* | Recursive depth-first. Baseline. Memory: O(depth). |
| `SORTED_DFS` | DFS with extensions sorted by PUB descending at each level (branch-and-bound best-child). |
| `TWO_PHASE_DFS` | Eager look-ahead pass collects high-EU patterns first, then DFS with raised threshold. |
| `BEST_FIRST` | Priority queue expanding highest-PUB node first. Finds large EU patterns earliest. |
| `WORST_FIRST` | Inverse priority queue (lowest PUB first). Useful as a pessimistic baseline. |
| `BREADTH_FIRST` | FIFO queue, explores by itemset size (all 2-itemsets before 3-itemsets). Memory: O(frontier). |
| `IDDFS` | Iterative deepening DFS with depth limits 1, 2, 3, … BFS order with DFS memory. |
| `RANDOM_DFS` | DFS with Fisher-Yates shuffled extension order per level. Breaks systematic bias. |

### Approximate Strategy (may miss some top-k patterns)

| Strategy | Description |
|---|---|
| `BEAM` | Level-by-level BFS retaining only top-`beamWidth` candidates by PUB. **WARNING: not exact.** |

---

## 7. Parallel Mining Architecture

### 7.1 ForkJoin Task Decomposition

The search space is the set of all item indices `[0, n)` ordered by PTWU ascending.
Each index **i** defines a prefix subtree: all itemsets whose smallest-ranked item is **i**.

`PrefixMiningTask` is a `RecursiveAction` that splits ranges:

```
range > fineGrainThreshold : binary split at PTWU-weighted midpoint
range ≤ fineGrainThreshold : one task per index (maximises work-stealing granularity)
range == 1                 : base case — mine single prefix sequentially
```

### 7.2 PTWU-Weighted Splitting

Instead of splitting at the midpoint of the index range, the splitter
(`WorkBalancedSplitter`) finds the index where cumulative PTWU reaches half the
range total. High-PTWU prefixes have larger subtrees; balancing by PTWU produces
more equal work across threads.

### 7.3 Thread Safety

| Component | Strategy |
|---|---|
| `UtilityProbabilityList` | Immutable after construction. Read-only during Phase 5. |
| `TopKPatternCollector` | `ReentrantLock` on mutations. `volatile admissionThreshold` for lock-free fast-path. |
| `initialMiningThreshold` | Written once in Phase 4, then `volatile`-read by all ForkJoin threads. |
| Single-item lists | Written in Phase 2, before `ForkJoinPool.invoke()` establishes a happens-before edge. |

### 7.4 Parallelization Scope

Controlled by `--scope` for experimental comparison:

| Scope | Parallel phases |
|---|---|
| `SEQUENTIAL` | None — fully single-threaded |
| `PARALLEL_PREP` | Phases 1–2 only |
| `PARALLEL_MINING` | Phase 5 only |
| `FULL_PARALLEL` *(default)* | Phases 1–2 and Phase 5 |

---

## 8. Handling Positive and Negative Utilities

### 8.1 PTWU Remains a Safe Upper Bound

PTU(T) sums only positive-profit utilities, so PTWU(i) ignores negative contributions:

```
EU(X) ≤ PTWU(i)   for any i ∈ X,  regardless of other items' profit signs
```

### 8.2 Suffix Sums Exclude Negatives

`ru(X, T)` sums only positive-profit items ranked after X in T. Including negative items
would destroy the upper-bound property.

### 8.3 EU Computation Is Exact

The EU aggregate in the UPU-List sums `u(X,T) × P(X,T)` over all transactions without
filtering by profit sign. The result is the exact expected utility, which may be negative.

### 8.4 Negative-Profit Items Are Naturally Pruned

Once the Top-K heap contains patterns with positive EU, the dynamic threshold exceeds zero.
Any pattern whose EU is negative is immediately rejected. Negative-profit extensions
cause the joined EU to drop below the prefix EU, quickly falling below the threshold.
No explicit pre-filtering is required for correctness (though it would improve performance).

---

## 9. Numerical Stability

### 9.1 Log-Space Probability Accumulation

All per-transaction probabilities are stored as `log P(X, T)`. The join adds log-probabilities.
EP is computed via:

```
log(1 − EP(X)) = Σ_{T} log(1 − P(X, T))
EP(X) = 1 − exp(above sum)
```

### 9.2 Catastrophic-Cancellation Prevention

When `P(i, T) < 0.5`, the complement `log(1 − P)` is computed via `Math.log1p(−P)` rather
than `Math.log(1.0 − P)`. This avoids precision loss in `1 − P` when P is near zero.

### 9.3 Underflow Guard

`LOG_ZERO = −700.0` acts as a floor for all log-probability values.
`exp(−700) ≈ 10⁻³⁰⁴`, well above the IEEE 754 `double` minimum normal.
When the accumulator reaches `LOG_ZERO`, EP is clamped to 1.0.

### 9.4 Epsilon Tolerance

All threshold comparisons use `ε = 1e-10`:

```
prune if: value < threshold − ε
```

This prevents spurious pruning due to floating-point rounding at boundary values.

---

## 10. Build and Run

### 10.1 Requirements

- JDK 22 or later
- No external dependencies

### 10.2 Compile

```bash
# From the ChacChanLaFinal/ directory
javac -cp src $(find src/oop -name "*.java" | tr '\n' ' ')
```

Or equivalently:

```bash
cd src
find oop -name "*.java" -print0 | xargs -0 javac -d ../bin
```

### 10.3 Run

```bash
java -cp src oop.cli.CommandLineInterface <database> <profits> <k> <minProb> [options]
```

**Required arguments:**

| Argument | Description |
|---|---|
| `<database>` | Path to transaction database file |
| `<profits>` | Path to profit table file |
| `<k>` | Number of top patterns to return (positive integer) |
| `<minProb>` | Minimum existential probability threshold (`0.0` to `1.0`) |

**Optional flags:**

| Flag | Default | Description |
|---|---|---|
| `--debug` | off | Print phase-level progress to stderr |
| `--verbose` | off | Detailed debug output (implies `--debug`) |
| `--parallelism N` | available processors | Thread count for ForkJoinPool |
| `--strategy S` | `DFS` | Search strategy (see §6) |
| `--beam-width N` | `100` | Beam width for `BEAM` strategy |
| `--scope S` | `FULL_PARALLEL` | Parallelization scope (see §7.4) |
| `--fine-grain N` | `16` | Work-stealing granularity threshold |
| `--no-ep-pruning` | — | Disable Tier-1 EP pruning |
| `--no-ptwu-pruning` | — | Disable Tier-2 PTWU pruning |
| `--threshold-log <path>` | — | Log admission threshold evolution to CSV |

### 10.4 Examples

```bash
# Mushroom dataset, top-20, no probability filter
java -cp src oop.cli.CommandLineInterface data/mushroom_database.txt data/mushroom_profits.txt 20 0.0

# Chess dataset, top-50, minProb = 0.5, with debug output
java -cp src oop.cli.CommandLineInterface data/chess_database.txt data/chess_profits.txt 50 0.5 --debug

# Best-First strategy, parallel mining only, 8 threads
java -cp src oop.cli.CommandLineInterface data/mushroom_database.txt data/mushroom_profits.txt 10 0.0 \
    --strategy BEST_FIRST --scope PARALLEL_MINING --parallelism 8

# Approximate Beam Search with beam width 50
java -cp src oop.cli.CommandLineInterface data/mushroom_database.txt data/mushroom_profits.txt 20 0.0 \
    --strategy BEAM --beam-width 50

# Log threshold evolution to CSV
java -cp src oop.cli.CommandLineInterface data/chess_database.txt data/chess_profits.txt 20 0.0 \
    --threshold-log results/threshold_chess.csv
```

### 10.5 Dataset Sampler Utility

```bash
# Sample 50% of a database with a fixed seed for reproducibility
java -cp src oop.cli.DatasetSampler data/mushroom_database.txt data/mushroom_50pct.txt 0.5 42
```

---

## 11. Input / Output Format

### 11.1 Transaction Database File

One transaction per line. Each line is whitespace-separated tokens of the form:

```
itemId:quantity:probability
```

Example:
```
1:2:0.8 3:1:0.9 7:3:0.65
2:1:0.7 3:2:1.0 5:1:0.45
```

- Probabilities must be in `(0, 1]`.
- If the same item ID appears twice on one line, the last occurrence is retained (quantities are **not** summed).

### 11.2 Profit Table File

One item per line:

```
itemId profit
```

Negative profits are supported.

Example:
```
1  10.5
2  -3.2
3   7.8
```

### 11.3 Output

Printed to stdout in descending EU order:
```
=================================================
TOP-20 HIGH-UTILITY PATTERNS
=================================================
Rank   Pattern                                  Expected Util   Exist Prob
-------------------------------------------------
1      {6, 21, 42}                              187.4200        0.999982
2      {4, 11}                                  165.8300        0.998400
...
=================================================
Execution time: 0.042 seconds
Patterns found: 20
Memory used: 12.34 MB
=================================================
```

---

## 12. Project Structure

```
ChacChanLaFinal/
├── src/
│   └── oop/                            OOP implementation (active)
│       ├── cli/                        Entry point and argument parsing
│       │   ├── CommandLineInterface.java
│       │   ├── ArgumentParser.java
│       │   ├── ResultFormatter.java
│       │   └── DatasetSampler.java
│       ├── application/                Orchestration and configuration
│       │   ├── MiningOrchestrator.java   Five-phase pipeline coordinator
│       │   ├── MiningConfiguration.java  Immutable parameter value object (Builder)
│       │   └── MiningContext.java        Inter-phase mutable state container
│       ├── domain/
│       │   ├── model/                  Core value objects
│       │   │   ├── Transaction.java
│       │   │   ├── ProfitTable.java
│       │   │   ├── ItemInfo.java
│       │   │   ├── ItemRanking.java
│       │   │   ├── HighUtilityPattern.java
│       │   │   └── UtilityProbabilityList.java
│       │   ├── engine/                 Search traversal strategies
│       │   │   ├── SearchEngine.java         (interface)
│       │   │   ├── PatternCollector.java      (interface)
│       │   │   ├── UPUListJoiner.java
│       │   │   ├── SearchNode.java
│       │   │   ├── PatternGrowthEngine.java   DFS
│       │   │   ├── SortedDFSEngine.java
│       │   │   ├── TwoPhaseDFSEngine.java
│       │   │   ├── BestFirstSearchEngine.java
│       │   │   ├── WorstFirstSearchEngine.java
│       │   │   ├── BreadthFirstSearchEngine.java
│       │   │   ├── IterativeDeepeningEngine.java
│       │   │   ├── RandomDFSEngine.java
│       │   │   └── BeamSearchEngine.java      (approximate)
│       │   ├── collection/             Top-K result management
│       │   │   └── TopKPatternCollector.java
│       │   └── pruning/               Pruning strategy framework
│       │       ├── PruningStrategy.java       (interface)
│       │       ├── CompositePruningStrategy.java
│       │       ├── ExistentialProbabilityPruner.java
│       │       ├── PTWUPruner.java
│       │       └── PositiveUpperBoundPruner.java
│       └── infrastructure/
│           ├── computation/            Phase 1–2 compute logic
│           │   ├── PTWUCalculator.java
│           │   ├── SuffixSumCalculator.java
│           │   └── ProbabilityModel.java
│           ├── io/                     File I/O abstractions
│           │   ├── TransactionReader.java    (interface)
│           │   ├── ProfitTableReader.java    (interface)
│           │   ├── FileTransactionReader.java
│           │   └── FileProfitTableReader.java
│           ├── parallel/              ForkJoin parallelism
│           │   ├── PrefixMiningTask.java
│           │   ├── TwoThresholdCoordinator.java
│           │   └── WorkBalancedSplitter.java
│           └── util/
│               ├── NumericalConstants.java
│               └── ValidationUtils.java
├── data/
│   ├── chess_database.txt             Certain database (all P = 1.0), 51 items
│   ├── chess_profits.txt              13 items with negative profit
│   ├── mushroom_database.txt          Uncertain database (P ∈ [0.5, 1.0]), 119 items
│   ├── mushroom_profits.txt           26 items with negative profit
│   ├── connect_database.txt
│   ├── retail_database.txt
│   └── kosarak_database.txt
├── results/                           Experiment output directory
├── CLAUDE.md                          Developer guidance for Claude Code
└── README.md                          This file
```

---

## 13. Datasets

### 13.1 Chess

| Property | Value |
|---|---|
| Source | Chess endgame database (transformed) |
| Distinct items | 51 |
| Items with negative profit | 13 |
| Probability range | 1.0 (all probabilities = 1.0 — **certain** database) |
| Primary use | Baseline correctness; EU reduces to classical (non-probabilistic) utility |

> **Note:** Chess does not exercise the uncertainty handling of the algorithm.
> Use Mushroom for probabilistic validation.

### 13.2 Mushroom

| Property | Value |
|---|---|
| Source | UCI Mushroom dataset (transformed) |
| Distinct items | 119 |
| Items with negative profit | 26 (profits as low as −47.45) |
| Probability range | [0.50, 1.00] |
| Primary use | Full uncertainty + negative-utility validation |

### 13.3 Other Included Datasets

| Dataset | Description |
|---|---|
| `connect` | Game tree database |
| `retail` | Retail transaction data |
| `kosarak` | Click-stream data |

---

## 14. Complexity Analysis

Let **n** = transactions, **d** = distinct items after Phase-1 filtering, **k** = target count.

| Phase | Time | Space |
|---|---|---|
| 1 — PTWU + EP | O(n × avg\_items) | O(d) |
| 2 — Ranking | O(d log d) | O(d) |
| 2 — UPU-List construction | O(n × avg\_items × log(avg\_items)) | O(n × d) worst case |
| 3 — Single-item evaluation | O(d × log k) | O(k) heap |
| 5 — Mining | O(candidates × join\_cost) | O(n) per UPU-List |

The join of two UPU-Lists is **O(min(|L₁|, |L₂|))** via two-pointer merge.

Total candidates explored depends on pruning effectiveness. Worst case is O(2^d);
in practice the three-tier pruning and rising dynamic threshold reduce this dramatically.
Top-K admission/eviction is **O(log k)** per pattern.

---

## 15. Known Limitations

### 15.1 Duplicate Item IDs in Transactions

If a transaction line contains the same item ID more than once, only the last occurrence
is retained and quantities are **not** accumulated. The Chess dataset contains such duplicates.
To accumulate quantities instead, replace `put(item, qty)` with `merge(item, qty, Integer::sum)`
in `FileTransactionReader.parseLine`.

### 15.2 Negative-Profit Items Are Not Pre-Filtered

Negative-profit items are included in extension candidates and require a full UPU-List join
before being pruned by the threshold. Pre-filtering them would eliminate unnecessary
join work without affecting correctness.

### 15.3 PTWU Upper Bound Looseness

`PTWU(X ∪ Y) = min(PTWU(X), PTWU(Y))` is valid but not tight. The exact PTWU of the joined
itemset equals the sum of PTU(T) over the transaction intersection, computable in O(|joined|)
from the merged entries. Tighter bounds would enable more aggressive pruning at the cost of
an extra pass.

### 15.4 Beam Search Is Approximate

`BEAM` strategy may return fewer than k patterns or miss some true top-k patterns.
Use any exact strategy for publication-quality results.

### 15.5 Random DFS Seed Is Fixed

`RandomDFSEngine` uses a hard-coded seed of `42`. For reproducible experiments this
is intentional; for sensitivity analysis, expose the seed as a CLI parameter.

---

## 16. References

1. Lin, C.-W.; Phan, T.-H.; Tseng, S.-H.; Han, H.-S. "Mining High-Utility Itemsets from
   Uncertain Databases." *ICDE 2014*.

2. Tseng, V.S.; Wu, C.-W.; Fournier-Viger, P.; Yu, P.S. "Efficient Algorithms for Mining
   the Concise and Lossless Representation of High Utility Itemsets." *TKDE 2015*.

3. Fournier-Viger, P.; Lin, J.C.-Y.; Vo, B.; et al. "A Survey of Itemset Mining."
   *WIRES Data Mining and Knowledge Discovery 2017*.

4. Gan, W.; Lin, J.C.-Y.; Chao, H.-C.; Fournier-Viger, P. "HUOPM: High-Utility
   Occupancy Pattern Mining." *IEEE TCYB 2020*.

5. Krishnamoorthy, S. "Mining Top-K High Utility Itemsets with Effective Threshold
   Raising Strategies." *Expert Systems with Applications 2019*.

6. Zida, S.; Fournier-Viger, P.; Lin, J.C.-Y.; Wu, C.-W.; Tseng, V.S. "EFIM: A Fast
   and Memory Efficient Algorithm for High-Utility Itemset Mining." *KAIS 2017*.

7. Deng, Z.; Wang, Z.; Jiang, J. "A New Algorithm for Fast Mining Frequent Itemsets
   Using N-Lists." *Sci. China Inf. Sci. 2012*.

8. Vitter, J.S. "Random Sampling with a Reservoir." *ACM TOMS 1985*.

---

*This README documents the PTKHUIMiner OOP implementation.*
*Algorithm, data structures, and analysis are part of the paper*
*"Solutions to the Problem of Mining Top-K High-Utility Itemsets from Uncertain*
*Databases with Both Positive and Negative Utilities" — target venue: PLOS ONE.*
