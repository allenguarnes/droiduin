// String switch: javac lowers it to a hashCode() switch plus equals() and a
// second int switch. Includes hash collisions ("Aa" vs "BB") and null.
public class SwitchString {
    static int code(String s) {
        switch (s) {
            case "Aa": return 1;
            case "BB": return 2;
            case "AaAa": return 3;
            case "BBBB": return 4;
            case "AaBB": return 5;
            case "": return 6;
            case "hello": return 7;
            case "été": return 8;
            default: return -1;
        }
    }

    static String fall(String s) {
        StringBuilder sb = new StringBuilder();
        switch (s) {
            case "a": sb.append("A");
            case "b": sb.append("B"); break;
            case "c": sb.append("C");
            default: sb.append("D");
        }
        return sb.toString();
    }

    public static void main(String[] args) {
        String[] ins = {"Aa", "BB", "AaAa", "BBBB", "AaBB", "BBAa", "", "hello", "Hello", "été", "x"};
        for (String s : ins) System.out.println("[" + s + "] hash " + s.hashCode() + " -> " + code(s));
        for (String s : new String[] {"a", "b", "c", "z"}) System.out.print(fall(s) + " ");
        System.out.println();
        try {
            code(null);
        } catch (NullPointerException e) {
            System.out.println("null switch: " + e.getClass().getName());
        }
        // Built strings (not interned literals) must still match.
        String built = new StringBuilder("hel").append("lo").toString();
        // Identity of a runtime-built string vs a literal is unspecified after d8 folding.
        System.out.println(code(built) + " " + (built.intern() == "hello"));
        System.out.println(code(new String(new char[] {'B', 'B'})));
    }
}
