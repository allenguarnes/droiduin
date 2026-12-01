// java.util.ArrayList iterators as Android's: the translator creates droiduin.runtime.ArrayList
// (a subclass) where the app creates an ArrayList, whose iterators capture the list's size
// when created. Adding while visiting the last element ends the loop (the JDK throws
// ConcurrentModificationException); removing while visiting the second-to-last one throws
// (the JDK ends silently). The expected half runs on the JDK, so it prints Android's outcome
// where they differ; the translated half always has the stand-in on its class path (run.sh).
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Arrays;
import java.util.ListIterator;
import java.util.NoSuchElementException;

public class ArrayListIterators {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.ArrayList");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    static ArrayList<String> abc() {
        ArrayList<String> l = new ArrayList<>();
        l.add("a");
        l.add("b");
        l.add("c");
        return l;
    }

    /** Prints {@code out}; on the JDK half, Android's outcome {@code android} instead. */
    static void show(String what, String out, String android) {
        System.out.println(what + ": " + (TRANSLATED ? out : android));
    }

    static String addDuringLast() {
        ArrayList<String> l = abc();
        StringBuilder seen = new StringBuilder();
        try {
            for (String s : l) {
                seen.append(s);
                if (s.equals("c")) {
                    l.add("d");
                }
            }
            return "ended seen=" + seen + " list=" + l;
        } catch (ConcurrentModificationException e) {
            return "CME seen=" + seen;
        }
    }

    static String removeAtSecondToLast() {
        ArrayList<String> l = abc();
        StringBuilder seen = new StringBuilder();
        try {
            for (String s : l) {
                seen.append(s);
                if (s.equals("b")) {
                    l.remove(s);
                }
            }
            return "ended seen=" + seen + " list=" + l;
        } catch (ConcurrentModificationException e) {
            return "CME seen=" + seen;
        }
    }

    static String removeAtFirst() {
        ArrayList<String> l = abc();
        try {
            for (String s : l) {
                if (s.equals("a")) {
                    l.remove(s);
                }
            }
            return "ended " + l;
        } catch (ConcurrentModificationException e) {
            return "CME";
        }
    }

    public static void main(String[] args) throws Exception {
        show("add during last", addDuringLast(), "ended seen=abc list=[a, b, c, d]");
        show("remove at second-to-last", removeAtSecondToLast(), "CME seen=ab");
        System.out.println("remove at first: " + removeAtFirst());

        ArrayList<Integer> nums = new ArrayList<>(Arrays.asList(1, 2, 3, 4, 5, 6));
        for (Iterator<Integer> it = nums.iterator(); it.hasNext(); ) {
            if (it.next() % 2 == 0) {
                it.remove();
            }
        }
        System.out.println("iterator remove: " + nums);
        Iterator<Integer> done = nums.iterator();
        while (done.hasNext()) {
            done.next();
        }
        try {
            done.next();
        } catch (NoSuchElementException e) {
            System.out.println("past end: NoSuchElementException");
        }
        try {
            nums.iterator().remove();
        } catch (IllegalStateException e) {
            System.out.println("remove before next: IllegalStateException");
        }

        ArrayList<String> l = new ArrayList<>(abc());
        ListIterator<String> li = l.listIterator(1);
        li.next();
        li.set("B");
        li.add("x");
        StringBuilder rest = new StringBuilder();
        while (li.hasNext()) {
            rest.append(li.next());
        }
        StringBuilder back = new StringBuilder();
        while (li.hasPrevious()) {
            back.append(li.previousIndex()).append(li.previous());
        }
        System.out.println("list iterator: " + l + " rest=" + rest + " back=" + back);
        try {
            l.listIterator(9);
        } catch (IndexOutOfBoundsException e) {
            System.out.println("listIterator(9): IndexOutOfBoundsException");
        }

        StringBuilder each = new StringBuilder();
        Iterator<String> it = abc().iterator();
        it.next();
        it.forEachRemaining(each::append);
        System.out.println("forEachRemaining: " + each + " hasNext=" + it.hasNext());

        ArrayList<String> grow = abc();
        try {
            grow.iterator().forEachRemaining(s -> grow.add(s));
            System.out.println("forEachRemaining add: ended");
        } catch (ConcurrentModificationException e) {
            System.out.println("forEachRemaining add: CME " + grow);
        }

        ArrayList<String> copy = abc();
        @SuppressWarnings("unchecked")
        ArrayList<String> clone = (ArrayList<String>) copy.clone();
        clone.add("d");
        System.out.println("clone: " + clone + " " + copy + " " + addDuringLastOf(clone));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(abc());
        }
        Object read;
        try (ObjectInputStream in =
                new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            read = in.readObject();
        }
        System.out.println("serialized: " + read.getClass().getName() + " " + read
                + " equal=" + read.equals(abc()) + " " + abc().equals(read));
    }

    /** Whether adding while visiting the last element of a clone ends the loop. */
    static String addDuringLastOf(ArrayList<String> l) {
        try {
            for (String s : l) {
                if (s.equals("d")) {
                    l.add("e");
                }
            }
            return "ended";
        } catch (ConcurrentModificationException e) {
            return TRANSLATED ? "CME" : "ended";
        }
    }
}
