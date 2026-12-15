/*
 * Copyright 2016 Google Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.palantir.javaformat;

import static java.util.Objects.checkFromToIndex;

import com.google.common.collect.Iterators;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import org.jspecify.annotations.Nullable;

/** Platform-independent newline handling. */
public class Newlines {

    /** Returns the number of line breaks in the input. */
    public static int count(String input) {
        return Iterators.size(lineOffsetIterator(input)) - 1;
    }

    /** Returns the offset after the first break in the input, or {@code -1}. */
    public static int firstBreak(String input) {
        return nextLineStart(input, 0);
    }

    private static int nextLineStart(String input, int start) {
        var end = lineEnd(input, start, input.length());
        return end == input.length() ? -1 : end + hasNewlineAt(input, end);
    }

    // Ordered: "\r\n" has to be tried before "\r" and "\n".
    private static final List<String> BREAKS = List.of("\r\n", "\n", "\r");

    /** Returns true if the entire input string is a recognized line break. */
    public static boolean isNewline(String input) {
        return BREAKS.contains(input);
    }

    /** Returns true if the character is part of a line break. */
    public static boolean isNewline(char c) {
        return c == '\n' || c == '\r';
    }

    /** Returns the offset of the first CR or LF in {@code [start, end)}, or {@code end} if there is none. */
    public static int lineEnd(String input, int start, int end) {
        checkFromToIndex(start, end, input.length());
        for (var i = start; i < end; i++) {
            if (isNewline(input.charAt(i))) {
                return i;
            }
        }
        return end;
    }

    /** Returns the length of the newline sequence at the current offset, or {@code -1}. */
    public static int hasNewlineAt(String input, int idx) {
        for (String b : BREAKS) {
            if (input.startsWith(b, idx)) {
                return b.length();
            }
        }
        return -1;
    }

    /** Returns the terminating line break in the input, or {@code null} if the input does not end in a break. */
    @Nullable
    public static String getLineEnding(String input) {
        for (String b : BREAKS) {
            if (input.endsWith(b)) {
                return b;
            }
        }
        return null;
    }

    /**
     * Returns the first line separator in the text, or {@code "\n"} if the text does not contain a single line
     * separator.
     */
    public static String guessLineSeparator(String text) {
        var end = lineEnd(text, 0, text.length());
        return end == text.length() ? "\n" : text.substring(end, end + hasNewlineAt(text, end));
    }

    /** Returns true if the input contains any line breaks. */
    public static boolean containsBreaks(String text) {
        return lineEnd(text, 0, text.length()) < text.length();
    }

    /** Returns an iterator over the start offsets of lines in the input. */
    public static Iterator<Integer> lineOffsetIterator(String input) {
        return new LineOffsetIterator(input);
    }

    /** Returns an iterator over lines in the input, including trailing whitespace. */
    public static Iterator<String> lineIterator(String input) {
        return new LineIterator(input);
    }

    private static final class LineOffsetIterator implements Iterator<Integer> {

        private int curr = 0;
        private final String input;

        private LineOffsetIterator(String input) {
            this.input = input;
        }

        @Override
        public boolean hasNext() {
            return curr != -1;
        }

        @Override
        public Integer next() {
            if (curr == -1) {
                throw new NoSuchElementException();
            }
            var result = curr;
            curr = nextLineStart(input, curr);
            return result;
        }

        @Override
        public void remove() {
            throw new UnsupportedOperationException("remove");
        }
    }

    private static final class LineIterator implements Iterator<String> {

        int idx;

        private final String input;
        private final Iterator<Integer> indices;

        private LineIterator(String input) {
            this.input = input;
            this.indices = lineOffsetIterator(input);
            idx = indices.next(); // read leading 0
        }

        private String advance() {
            int last = idx;
            if (indices.hasNext()) {
                idx = indices.next();
            } else if (hasNext()) {
                // no terminal line break
                idx = input.length();
            } else {
                throw new NoSuchElementException();
            }
            return input.substring(last, idx);
        }

        @Override
        public boolean hasNext() {
            return idx < input.length();
        }

        @Override
        public String next() {
            return advance();
        }

        @Override
        public void remove() {
            throw new UnsupportedOperationException("remove");
        }
    }
}
