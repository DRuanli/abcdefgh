package oop.cli;

import java.io.*;
import java.util.*;

/**
 * Stand-alone utility that produces a random sub-sample of a transaction database.
 *
 * <p>Useful for scaling experiments: mine the same dataset at 25 %, 50 %, 75 %
 * and 100 % size to observe how runtime and pattern quality scale with |DB|.
 *
 * <h3>Algorithm</h3>
 * Reservoir sampling (Vitter's Algorithm R) with a user-supplied seed produces
 * an unbiased random sample of exactly {@code round(|DB| × fraction)} lines.
 * Using a fixed seed makes experiments reproducible.
 *
 * <h3>Usage</h3>
 * <pre>
 *   java oop.cli.DatasetSampler &lt;input_db&gt; &lt;output_db&gt; &lt;fraction&gt; [seed]
 *   java oop.cli.DatasetSampler input.txt sample25.txt 0.25        # 25 %, seed=12345
 *   java oop.cli.DatasetSampler input.txt sample50.txt 0.5 42      # 50 %, seed=42
 * </pre>
 *
 * <p>The profit table is not modified — all item IDs remain valid even if some
 * items no longer appear in the sampled database.
 */
public final class DatasetSampler {

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("Usage: java oop.cli.DatasetSampler <input_db> <output_db> <fraction> [seed]");
            System.err.println("  fraction: 0.0 < fraction <= 1.0");
            System.exit(1);
        }

        String inputPath = args[0];
        String outputPath = args[1];
        double fraction = Double.parseDouble(args[2]);
        long seed = args.length >= 4 ? Long.parseLong(args[3]) : 12345L;

        if (fraction <= 0 || fraction > 1.0) {
            System.err.println("fraction must be in (0, 1]");
            System.exit(1);
        }

        // Read all lines
        List<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(inputPath))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    lines.add(line);
                }
            }
        }

        int totalLines = lines.size();
        int targetCount = Math.max(1, (int) Math.round(totalLines * fraction));

        // Reservoir sampling for exact count
        Random rng = new Random(seed);
        List<String> reservoir = new ArrayList<>(lines.subList(0, Math.min(targetCount, totalLines)));
        for (int i = targetCount; i < totalLines; i++) {
            int j = rng.nextInt(i + 1);
            if (j < targetCount) {
                reservoir.set(j, lines.get(i));
            }
        }

        // Sort by original order (preserve transaction ID order if lines have TID prefix)
        // Lines are kept in reservoir order which is sufficient for mining

        try (PrintWriter pw = new PrintWriter(new FileWriter(outputPath))) {
            for (String line : reservoir) {
                pw.println(line);
            }
        }

        System.out.printf("Sampled %d / %d transactions (%.1f%%) -> %s%n",
            reservoir.size(), totalLines, 100.0 * reservoir.size() / totalLines, outputPath);
    }
}
