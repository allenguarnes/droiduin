package droiduin.runtime;

import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * {@code java.util.ArrayList} whose iterators end where Android's do; the translator creates
 * it where an app creates a {@code java.util.ArrayList} (its {@code new} and constructor call
 * name this class; every other use still names the JDK's).
 * <p>
 * Android's {@code ArrayList} iterators remember the list's size when they are created, and
 * {@code hasNext()} compares the cursor with that limit (which their own {@code remove} and
 * {@code add} adjust), where the JDK's compares it with the list's current size. So:
 * <ul>
 *   <li>adding to the list while visiting its last element ends the loop on Android, where
 *       the JDK calls {@code next()} again and throws {@code ConcurrentModificationException}
 *       (TikTok adds from inside such a loop);
 *   <li>removing an element while visiting the second-to-last one throws
 *       {@code ConcurrentModificationException} on Android, where the JDK ends the loop
 *       silently.
 * </ul>
 * Everything else is the JDK's. Serialized, an instance is a plain
 * {@code java.util.ArrayList}.
 */
public class ArrayList<E> extends java.util.ArrayList<E> implements StandIns.StandIn {
    private static final long serialVersionUID = 1L;

    public ArrayList() {
        super();
    }

    public ArrayList(int initialCapacity) {
        super(initialCapacity);
    }

    public ArrayList(Collection<? extends E> c) {
        super(c);
    }

    @Override
    public Iterator<E> iterator() {
        return new Itr(0);
    }

    @Override
    public ListIterator<E> listIterator() {
        return new Itr(0);
    }

    @Override
    public ListIterator<E> listIterator(int index) {
        if (index < 0 || index > size()) {
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        return new Itr(index);
    }

    /** Serialized data names {@code java.util.ArrayList}, as on Android. */
    private Object writeReplace() {
        return new java.util.ArrayList<>(this);
    }

    /** Android's iterator and list iterator in one. */
    private final class Itr implements ListIterator<E> {
        /** The list's size when this iterator was created, moved by its own add/remove. */
        private int limit = size();
        private int cursor;
        private int lastRet = -1;
        private int expectedModCount = modCount;

        Itr(int index) {
            cursor = index;
        }

        @Override
        public boolean hasNext() {
            return cursor < limit;
        }

        @Override
        public E next() {
            checkForComodification();
            int i = cursor;
            if (i >= limit) {
                throw new NoSuchElementException();
            }
            E e = element(i);
            cursor = i + 1;
            lastRet = i;
            return e;
        }

        @Override
        public boolean hasPrevious() {
            return cursor != 0;
        }

        @Override
        public E previous() {
            checkForComodification();
            int i = cursor - 1;
            if (i < 0) {
                throw new NoSuchElementException();
            }
            E e = element(i);
            cursor = i;
            lastRet = i;
            return e;
        }

        @Override
        public int nextIndex() {
            return cursor;
        }

        @Override
        public int previousIndex() {
            return cursor - 1;
        }

        @Override
        public void remove() {
            if (lastRet < 0) {
                throw new IllegalStateException();
            }
            checkForComodification();
            try {
                ArrayList.this.remove(lastRet);
            } catch (IndexOutOfBoundsException e) {
                throw new ConcurrentModificationException();
            }
            cursor = lastRet;
            lastRet = -1;
            expectedModCount = modCount;
            limit--;
        }

        @Override
        public void set(E e) {
            if (lastRet < 0) {
                throw new IllegalStateException();
            }
            checkForComodification();
            try {
                ArrayList.this.set(lastRet, e);
            } catch (IndexOutOfBoundsException ex) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public void add(E e) {
            checkForComodification();
            int i = cursor;
            try {
                ArrayList.this.add(i, e);
            } catch (IndexOutOfBoundsException ex) {
                throw new ConcurrentModificationException();
            }
            cursor = i + 1;
            lastRet = -1;
            expectedModCount = modCount;
            limit++;
        }

        /** Android's: runs to the list's current size, not the limit. */
        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            int size = size();
            int i = cursor;
            if (i >= size) {
                return;
            }
            while (i != size && modCount == expectedModCount) {
                action.accept(element(i++));
            }
            cursor = i;
            lastRet = i - 1;
            checkForComodification();
        }

        /** Element {@code i}; an index past the end is a concurrent modification. */
        private E element(int i) {
            try {
                return get(i);
            } catch (IndexOutOfBoundsException e) {
                throw new ConcurrentModificationException();
            }
        }

        private void checkForComodification() {
            if (modCount != expectedModCount) {
                throw new ConcurrentModificationException();
            }
        }
    }
}
