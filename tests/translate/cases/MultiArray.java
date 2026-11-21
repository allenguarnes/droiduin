import java.util.Arrays;

// Multi-dimensional arrays (d8 turns multianewarray into a filled-new-array of
// dimensions plus java.lang.reflect.Array.newInstance), jagged arrays, default
// values, and array exceptions including ArrayStoreException.
public class MultiArray {
    public static void main(String[] args) {
        int[][] grid = new int[3][4];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 4; j++) grid[i][j] = i * 10 + j;
        System.out.println(Arrays.deepToString(grid));
        long[][][] cube = new long[2][3][2];
        cube[1][2][1] = Long.MAX_VALUE;
        System.out.println(Arrays.deepToString(cube));
        String[][] partial = new String[2][];
        partial[1] = new String[] {"x", null};
        System.out.println(Arrays.deepToString(partial));
        double[][] dd = new double[2][2];
        boolean[][] zz = new boolean[1][3];
        char[][] cc = new char[2][1];
        byte[][] bb = new byte[1][2];
        short[][] sh = new short[1][1];
        float[][] ff = new float[1][2];
        Object[][] oo = new Object[1][1];
        System.out.println(Arrays.deepToString(dd) + Arrays.deepToString(zz) + (int) cc[1][0]
                + Arrays.deepToString(bb) + Arrays.deepToString(sh) + Arrays.deepToString(ff) + Arrays.deepToString(oo));
        int n = args.length + 2;
        int[][] dyn = new int[n][n + 1];
        System.out.println(dyn.length + "x" + dyn[0].length);
        int[][] jag = {{1}, {2, 3}, {}, {4, 5, 6}};
        int total = 0;
        for (int[] row : jag) for (int v : row) total += v;
        System.out.println("jag total " + total + " rows " + jag.length + " last " + jag[3].length);
        System.out.println(grid.getClass().getName() + " " + cube.getClass().getName() + " " + partial.getClass().getName());
        System.out.println(grid[0].getClass().getComponentType() + " " + partial.getClass().getComponentType().getSimpleName());

        // ArrayStoreException through a covariant array reference.
        Object[] objs = new String[2];
        try {
            objs[0] = "fine";
            objs[1] = Integer.valueOf(1);
            System.out.println("no ASE");
        } catch (ArrayStoreException e) {
            System.out.println("store: " + e.getClass().getName() + " " + objs[0]);
        }
        Object[][] rows = new Integer[1][1];
        try {
            rows[0] = new String[1];
        } catch (ArrayStoreException e) {
            System.out.println("row store: " + e.getClass().getName());
        }
        Number[] nums = new Integer[1];
        try {
            nums[0] = Long.valueOf(1);
        } catch (ArrayStoreException e) {
            System.out.println("number store: " + e.getClass().getName());
        }
        try {
            int[] neg = new int[n - 10];
            System.out.println(neg.length);
        } catch (NegativeArraySizeException e) {
            System.out.println("negative: " + e.getClass().getName());
        }
        try {
            int[][] neg2 = new int[1][n - 10];
            System.out.println(neg2.length);
        } catch (NegativeArraySizeException e) {
            System.out.println("negative 2d: " + e.getClass().getName());
        }
        try {
            grid[3][0] = 1;
        } catch (ArrayIndexOutOfBoundsException e) {
            System.out.println("oob: " + e.getClass().getName());
        }
        try {
            System.out.println(grid[0][-1]);
        } catch (ArrayIndexOutOfBoundsException e) {
            System.out.println("oob neg: " + e.getClass().getName());
        }
        try {
            System.out.println(partial[0][0]);
        } catch (NullPointerException e) {
            System.out.println("null row: " + e.getClass().getName());
        }
        int[] copy = grid[2].clone();
        copy[0] = -1;
        System.out.println(grid[2][0] + " " + copy[0] + " " + Arrays.equals(grid[1], grid[1].clone()));
        int[][] shallow = grid.clone();
        shallow[0][0] = 99;
        System.out.println(grid[0][0] + " " + (shallow[0] == grid[0]));
        Object o = grid;
        System.out.println((o instanceof Object[]) + " " + (o instanceof int[][]) + " " + (o instanceof long[][]));
    }
}
