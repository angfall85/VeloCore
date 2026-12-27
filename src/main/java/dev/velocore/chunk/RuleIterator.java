package dev.velocore.chunk;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/** A restartable iterator over a fixed list. Belongs to one surface rule, which one thread evaluates at a time. */
public final class RuleIterator implements Iterator<Object> {
    private final Object[] rules;
    private int next;

    public RuleIterator(List<?> rules) {
        this.rules = rules.toArray();
    }

    public RuleIterator restart() {
        this.next = 0;
        return this;
    }

    @Override
    public boolean hasNext() {
        return this.next < this.rules.length;
    }

    @Override
    public Object next() {
        if (this.next >= this.rules.length) throw new NoSuchElementException();
        return this.rules[this.next++];
    }
}
