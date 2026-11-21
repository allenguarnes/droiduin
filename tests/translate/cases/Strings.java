import java.util.Locale;

// String concatenation of every type (javac 8 target: StringBuilder chains),
// StringBuilder mutation, String methods, chars and code points.
public class Strings {
    public static void main(String[] args) {
        boolean z = true; byte b = -1; short s = 300; char c = 'q'; int i = -42; long l = 1L << 50;
        float f = 1.25f; double d = -0.1; Object o = null; String n = null; char[] cs = {'h', 'i'};
        System.out.println("z" + z + " b" + b + " s" + s + " c" + c + " i" + i + " l" + l + " f" + f + " d" + d + " o" + o + " n" + n);
        System.out.println(c + i + "|" + c + i + "|" + (char) (c + 1) + 1 + 2 + "|" + (1 + 2) + 'x');
        System.out.println("" + Float.NaN + Double.NEGATIVE_INFINITY + 1e-5 + 1e21 + 100.0f + 1e7 + 0.001f + Float.MIN_VALUE);
        System.out.println(String.valueOf(cs) + cs.length + String.valueOf((Object) null));
        String acc = "";
        for (int k = 0; k < 5; k++) acc += k;
        acc += 'c';
        acc += 1.5;
        acc += null;
        System.out.println(acc);
        StringBuilder sb = new StringBuilder();
        sb.append(1).append('a').append(2L).append(3.0f).append(4.0).append(true).append((String) null).append(cs).append(cs, 0, 1);
        System.out.println(sb + " " + sb.length());
        sb.setLength(5);
        sb.insert(0, "<<").insert(sb.length(), '>').reverse();
        System.out.println(sb);
        sb.setCharAt(0, 'X');
        sb.deleteCharAt(1).delete(0, 0).replace(1, 3, "--");
        System.out.println(sb + " " + sb.indexOf("-") + " " + sb.charAt(sb.length() - 1));
        String t = "  The Quick Brown Fox  ";
        System.out.println("[" + t.trim() + "] " + t.length() + " " + t.toLowerCase(Locale.ROOT).trim() + " " + t.indexOf('Q') + " " + t.lastIndexOf("o"));
        System.out.println(t.trim().replace('o', '0') + " " + t.contains("Brown") + " " + t.trim().split(" ").length + " " + String.join("_", t.trim().split("\\s+")));
        System.out.println("abc".compareTo("abd") + " " + "b".compareTo("a") + " " + "abc".compareToIgnoreCase("ABC") + " " + "".isEmpty());
        System.out.println("hello".substring(1, 3) + " " + "hello".charAt(4) + " " + "hello".hashCode() + " " + "".hashCode() + " " + "hello".matches("h.*o"));
        String emoji = "a😀b";
        System.out.println(emoji.length() + " " + emoji.codePointCount(0, emoji.length()) + " " + emoji.codePointAt(1) + " " + (int) emoji.charAt(2));
        System.out.println(String.format(Locale.ROOT, "%5d|%-5s|%08.3f|%x|%o|%e|%,d", 42, "ab", -3.14159, 255, 8, 12345.678, 1234567));
        System.out.println(Integer.toString(255, 16) + " " + Integer.parseInt("-ff", 16) + " " + Double.toString(1.0 / 3) + " " + Float.toString(1.0f / 3) + " " + Long.toString(-1L, 2).length());
        String interned = new String("lit").intern();
        System.out.println((interned == "lit") + " " + (new String("lit") == "lit") + " " + "lit".equals(new String("lit")));
        try {
            "abc".charAt(5);
        } catch (StringIndexOutOfBoundsException e) {
            System.out.println("charAt: " + e.getClass().getName());
        }
        char[] arr = "sorted".toCharArray();
        java.util.Arrays.sort(arr);
        System.out.println(new String(arr) + " " + String.valueOf(arr, 1, 3) + " " + new String(new byte[] {72, 105}, java.nio.charset.StandardCharsets.UTF_8));
    }
}
