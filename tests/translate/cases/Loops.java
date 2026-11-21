// Loops of every shape, labeled break/continue, loops with multiple exits,
// and variables live across back edges with changing values.
public class Loops {
    static int findFirst(int[][] grid, int target) {
        int found = -1;
        outer:
        for (int i = 0; i < grid.length; i++) {
            for (int j = 0; j < grid[i].length; j++) {
                if (grid[i][j] < 0) continue outer;
                if (grid[i][j] == target) { found = i * 100 + j; break outer; }
            }
        }
        return found;
    }

    static String primes(int n) {
        StringBuilder sb = new StringBuilder();
        candidates:
        for (int c = 2; sb.length() < n; c++) {
            for (int d = 2; d * d <= c; d++) if (c % d == 0) continue candidates;
            sb.append(c).append(' ');
        }
        return sb.toString().trim();
    }

    public static void main(String[] args) {
        int s = 0;
        for (int i = 0; i < 10; i++) s += i;
        int w = 0, k = 100;
        while (k > 1) { k = k % 2 == 0 ? k / 2 : 3 * k + 1; w++; }
        int d = 0;
        do { d++; } while (d < 0);
        System.out.println(s + " " + w + " " + d);
        int[][] grid = {{1, 2, 3}, {4, -5, 6}, {7, 8, 6}};
        System.out.println(findFirst(grid, 6) + " " + findFirst(grid, 8) + " " + findFirst(grid, 42));
        System.out.println(primes(30));
        // Labeled block (not a loop).
        block:
        {
            if (s > 10) break block;
            System.out.println("not printed");
        }
        // Infinite loop with break, and loop with return inside a try.
        int n = 0;
        for (;;) { if (++n * n > 200) break; }
        System.out.println("n " + n + " " + countdown(5));
        // Nested labeled continue with multiple levels.
        StringBuilder sb = new StringBuilder();
        a:
        for (int i = 0; i < 4; i++) {
            b:
            for (int j = 0; j < 4; j++) {
                for (int m = 0; m < 4; m++) {
                    if (m == j) continue b;
                    if (i + j + m == 5) continue a;
                    sb.append(i).append(j).append(m).append(',');
                }
            }
        }
        System.out.println(sb);
        // Enhanced for over an array and an Iterable.
        java.util.List<String> list = java.util.Arrays.asList("x", "y", "z");
        String joined = "";
        for (String e : list) joined += e;
        for (char c : joined.toCharArray()) joined += Character.toUpperCase(c);
        System.out.println(joined);
        // Loop-carried values of several types swapped every iteration.
        int a = 1; long b = 2; double c = 3; Object o = "o";
        for (int i = 0; i < 5; i++) {
            int ta = (int) b; long tb = (long) c; double tc = a + 0.5; Object to = o instanceof String ? (Object) Integer.valueOf(i) : (Object) ("s" + i);
            a = ta; b = tb; c = tc; o = to;
        }
        System.out.println(a + " " + b + " " + c + " " + o);
        // Countdown loop with an unsigned-looking condition.
        int bits = 0;
        for (int v = -1; v != 0; v >>>= 1) bits++;
        System.out.println("bits " + bits);
    }

    static int countdown(int n) {
        try {
            while (true) {
                if (n-- == 0) return -1;
                if (n == 2) return n * 10;
            }
        } finally {
            n = 999;
        }
    }
}
