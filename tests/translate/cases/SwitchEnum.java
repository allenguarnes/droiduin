// Enum switch: javac creates a synthetic $SwitchMap$ class indexed by
// ordinal(). Also enum methods, constant-specific bodies, valueOf errors.
public class SwitchEnum {
    enum Color { RED, GREEN, BLUE, ALPHA }

    enum Op {
        ADD("+") { int apply(int a, int b) { return a + b; } },
        SUB("-") { int apply(int a, int b) { return a - b; } },
        MUL("*") { int apply(int a, int b) { return a * b; } };

        final String sym;
        Op(String sym) { this.sym = sym; }
        abstract int apply(int a, int b);
    }

    static String name(Color c) {
        switch (c) {
            case RED: return "r";
            case GREEN: return "g";
            case BLUE: return "b";
            default: return "?";
        }
    }

    static int weight(Op op) {
        int w = 0;
        switch (op) {
            case MUL: w += 10;
            case ADD: w += 1; break;
            case SUB: w -= 1; break;
        }
        return w;
    }

    public static void main(String[] args) {
        for (Color c : Color.values()) System.out.println(c + " " + c.ordinal() + " " + name(c) + " " + c.compareTo(Color.GREEN));
        for (Op op : Op.values()) {
            System.out.println(op + " " + op.sym + " " + op.apply(7, 3) + " " + weight(op) + " " + (op.getClass() == Op.class)
                    + " " + op.getDeclaringClass().getSimpleName());
        }
        System.out.println(Color.valueOf("BLUE") + " " + Enum.valueOf(Op.class, "SUB").sym);
        try {
            Color.valueOf("PINK");
        } catch (IllegalArgumentException e) {
            System.out.println("valueOf: " + e.getClass().getName());
        }
        try {
            name(null);
        } catch (NullPointerException e) {
            System.out.println("null enum switch: " + e.getClass().getName());
        }
        java.util.EnumMap<Color, Integer> m = new java.util.EnumMap<>(Color.class);
        m.put(Color.BLUE, 3);
        m.put(Color.RED, 1);
        System.out.println(m + " " + java.util.EnumSet.complementOf(java.util.EnumSet.of(Color.GREEN)));
        System.out.println(Color.RED.name() + " " + Color.class.isEnum() + " " + Op.ADD.getClass().isEnum() + " " + Color.valueOf("RED").equals(Color.RED));
    }
}
