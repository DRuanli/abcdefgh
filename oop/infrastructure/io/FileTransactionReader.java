package oop.infrastructure.io;

import oop.domain.model.Transaction;

import java.io.*;
import java.util.*;

/**
 * File-based implementation of {@link TransactionReader}.
 *
 * <p>Reads transactions line by line from a plain-text file.
 * Each non-empty line is parsed as one transaction with TID assigned
 * sequentially starting from 1.
 *
 * <h3>Token format</h3>
 * {@code itemId:quantity:probability} (colon-separated triple, whitespace between tokens)
 *
 * <h3>Error handling</h3>
 * <ul>
 *   <li>Malformed tokens (bad numbers, wrong field count) are silently skipped.</li>
 *   <li>Probabilities outside {@code [0, 1]} produce a stderr warning and are skipped.</li>
 *   <li>Empty lines are ignored.</li>
 *   <li>Duplicate item IDs on one line retain the last occurrence (quantities are NOT summed).</li>
 * </ul>
 */
public final class FileTransactionReader implements TransactionReader {

    /**
     * Reads all transactions from the given file path.
     *
     * @param filePath path to the transaction database file
     * @return ordered list of parsed {@link Transaction} objects
     * @throws IOException if the file cannot be opened or read
     */
    @Override
    public List<Transaction> readTransactions(String filePath) throws IOException {
        List<Transaction> database = new ArrayList<>();
        int tid = 1;

        try (BufferedReader reader = new BufferedReader(new FileReader(filePath))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;

                Transaction trans = parseLine(line, tid++);
                if (trans != null) {
                    database.add(trans);
                }
            }
        }

        return database;
    }

    private Transaction parseLine(String line, int tid) {
        Map<Integer, Integer> quantities = new HashMap<>();
        Map<Integer, Double> probabilities = new HashMap<>();

        for (String token : line.trim().split("\\s+")) {
            String[] parts = token.split(":");
            if (parts.length == 3) {
                try {
                    int item = Integer.parseInt(parts[0]);
                    int qty = Integer.parseInt(parts[1]);
                    double prob = Double.parseDouble(parts[2]);

                    // Validate probability range
                    if (prob < 0.0 || prob > 1.0) {
                        System.err.println("Warning: Invalid probability " + prob +
                            " for item " + item + " in transaction " + tid + ", skipping");
                        continue;
                    }

                    quantities.put(item, qty);
                    probabilities.put(item, prob);
                } catch (NumberFormatException e) {
                    // Skip malformed token
                }
            }
        }

        if (quantities.isEmpty()) {
            return null;
        }

        return new Transaction(tid, quantities, probabilities);
    }
}
