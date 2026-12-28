import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Converts an IPv4 country CSV (start,end,CC with numeric addresses) into the compact binary
 * table the app loads: count, then all range starts, all range ends, and two ASCII bytes per code.
 * Usage: java GeoIpConvert.java input.csv output.bin
 */
public class GeoIpConvert {
    public static void main(String[] args) throws IOException {
        List<long[]> ranges = new ArrayList<>();
        List<String> codes = new ArrayList<>();
        for (String line : Files.readAllLines(Paths.get(args[0]))) {
            String[] p = line.trim().split(",");
            if (p.length < 3 || p[2].length() != 2) continue;
            long start = Long.parseLong(p[0]), end = Long.parseLong(p[1]);
            int last = ranges.size() - 1;
            if (last >= 0 && codes.get(last).equals(p[2]) && ranges.get(last)[1] + 1 == start) {
                ranges.get(last)[1] = end;
            } else {
                ranges.add(new long[]{start, end});
                codes.add(p[2]);
            }
        }
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(args[1])))) {
            out.writeInt(ranges.size());
            for (long[] r : ranges) out.writeInt((int) r[0]);
            for (long[] r : ranges) out.writeInt((int) r[1]);
            for (String c : codes) { out.writeByte(c.charAt(0)); out.writeByte(c.charAt(1)); }
        }
        System.out.println(ranges.size() + " ranges written");
    }
}
