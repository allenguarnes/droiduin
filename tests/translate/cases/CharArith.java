// char is an unsigned 16-bit int: arithmetic promotes to int, compound
// assignment truncates (int-to-char), aget-char/aput-char, char fields.
public class CharArith {
    static char sc = 'z';
    char ic;

    static char next(char c) { return (char) (c + 1); }

    public static void main(String[] args) {
        char c = 'A';
        System.out.println(c + 1);
        System.out.println((char) (c + 1));
        System.out.println("" + c + 1);
        c += 2;
        System.out.println(c);
        c++;
        System.out.println(c + " " + (int) c);
        char max = Character.MAX_VALUE;
        max++;
        System.out.println((int) max);
        char zero = 0;
        zero--;
        System.out.println((int) zero);
        System.out.println((int) (char) -1 + " " + (int) (char) 70000 + " " + (int) (char) 65.9);
        System.out.println((short) '￿' + " " + (byte) 'ƀ');
        System.out.println('a' + 'b' + " " + (char) ('a' + 'b' - 'a'));
        System.out.println(next('y') + " " + next('￿') + "|" + (int) next('￿'));
        char[] cs = "hello".toCharArray();
        for (int i = 0; i < cs.length; i++) cs[i] -= 32;
        System.out.println(new String(cs));
        cs[0] *= 2;
        System.out.println((int) cs[0]);
        sc++;
        CharArith o = new CharArith();
        o.ic = sc;
        o.ic += 1000;
        System.out.println((int) sc + " " + (int) o.ic);
        int sum = 0;
        for (char ch = 'a'; ch <= 'z'; ch++) sum += ch;
        System.out.println("sum " + sum);
        System.out.println(Character.isDigit('7') + " " + Character.toUpperCase('q') + " " + Character.getNumericValue('9'));
        System.out.println((char) 0x263A == '☺');
        char d = '5';
        int digit = d - '0';
        System.out.println(digit * 3);
        System.out.println(c > 'B' ? "gt" : "le");
        System.out.println(c / 2 + " " + c % 7 + " " + (c << 3) + " " + (c >> 1) + " " + (~c));
        // Switch on char.
        for (char ch : new char[] {'a', 'e', 'x', 'é', '￿'}) {
            switch (ch) {
                case 'a': case 'e': System.out.println("vowel " + ch); break;
                case '￿': System.out.println("max"); break;
                default: System.out.println("other " + (int) ch);
            }
        }
    }
}
