/*
 * (c) Copyright 2019 Palantir Technologies Inc. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.palantir.javaformat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.google.common.collect.Streams;
import com.google.common.truth.Truth;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;

final class NewlinesTest {
    @Test
    void lineEndStopsAtTheFirstBreakInsideTheRange() {
        var text = "\na\r\nb\nc\rd";
        Truth.assertThat(Newlines.lineEnd(text, 1, 9)).isEqualTo(2);
        Truth.assertThat(Newlines.lineEnd(text, 4, 9)).isEqualTo(5);
        Truth.assertThat(Newlines.lineEnd(text, 6, 9)).isEqualTo(7);
        Truth.assertThat(Newlines.lineEnd(text, 2, 4)).isEqualTo(2);
        Truth.assertThat(Newlines.lineEnd(text, 8, 9)).isEqualTo(9);
    }

    @Test
    void lineEndDoesNotReadPastTheToken() {
        var text = "/// first   \n/// second";
        Truth.assertThat(Newlines.lineEnd(text, 0, 9)).isEqualTo(9);
        Truth.assertThat(Newlines.lineEnd(text, 4, 4)).isEqualTo(4);
    }

    @Test
    void lineEndRejectsAnInvalidRangeEvenWhenTheFirstCharacterIsABreak() {
        assertThatThrownBy(() -> Newlines.lineEnd("\n", 0, 2)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void theFirstBreakDeterminesTheSeparatorAndTheNextLineStart() {
        for (var separator : List.of("\n", "\r", "\r\n")) {
            var input = "a" + separator + "b\n";
            Truth.assertThat(Newlines.guessLineSeparator(input)).isEqualTo(separator);
            Truth.assertThat(Newlines.containsBreaks(input)).isTrue();
            Truth.assertThat(Newlines.firstBreak(input)).isEqualTo(1 + separator.length());
        }
        Truth.assertThat(Newlines.guessLineSeparator("abc")).isEqualTo("\n");
        Truth.assertThat(Newlines.containsBreaks("abc")).isFalse();
        Truth.assertThat(Newlines.firstBreak("abc")).isEqualTo(-1);
    }

    @Test
    void offsets() {
        Truth.assertThat(Streams.stream(Newlines.lineOffsetIterator("foo\nbar\n"))
                        .toList())
                .containsExactly(0, 4, 8);
        Truth.assertThat(Streams.stream(Newlines.lineOffsetIterator("foo\nbar")).toList())
                .containsExactly(0, 4);

        Truth.assertThat(Streams.stream(Newlines.lineOffsetIterator("foo\rbar\r"))
                        .toList())
                .containsExactly(0, 4, 8);
        Truth.assertThat(Streams.stream(Newlines.lineOffsetIterator("foo\rbar")).toList())
                .containsExactly(0, 4);

        Truth.assertThat(Streams.stream(Newlines.lineOffsetIterator("foo\r\nbar\r\n"))
                        .toList())
                .containsExactly(0, 5, 10);
        Truth.assertThat(Streams.stream(Newlines.lineOffsetIterator("foo\r\nbar"))
                        .toList())
                .containsExactly(0, 5);
    }

    @Test
    void lines() {
        Truth.assertThat(Streams.stream(Newlines.lineIterator("foo\nbar\n")).toList())
                .containsExactly("foo\n", "bar\n");
        Truth.assertThat(Streams.stream(Newlines.lineIterator("foo\nbar")).toList())
                .containsExactly("foo\n", "bar");

        Truth.assertThat(Streams.stream(Newlines.lineIterator("foo\rbar\r")).toList())
                .containsExactly("foo\r", "bar\r");
        Truth.assertThat(Streams.stream(Newlines.lineIterator("foo\rbar")).toList())
                .containsExactly("foo\r", "bar");

        Truth.assertThat(Streams.stream(Newlines.lineIterator("foo\r\nbar\r\n")).toList())
                .containsExactly("foo\r\n", "bar\r\n");
        Truth.assertThat(Streams.stream(Newlines.lineIterator("foo\r\nbar")).toList())
                .containsExactly("foo\r\n", "bar");
    }

    @Test
    void terminalOffset() {
        Iterator<Integer> it = Newlines.lineOffsetIterator("foo\nbar\n");
        it.next();
        it.next();
        it.next();
        try {
            it.next();
            fail("fail");
        } catch (NoSuchElementException e) {
            // expected
        }

        it = Newlines.lineOffsetIterator("foo\nbar");
        it.next();
        it.next();
        try {
            it.next();
            fail("fail");
        } catch (NoSuchElementException e) {
            // expected
        }
    }

    @Test
    void terminalLine() {
        Iterator<String> it = Newlines.lineIterator("foo\nbar\n");
        it.next();
        it.next();
        try {
            it.next();
            fail("fail");
        } catch (NoSuchElementException e) {
            // expected
        }

        it = Newlines.lineIterator("foo\nbar");
        it.next();
        it.next();
        try {
            it.next();
            fail("fail");
        } catch (NoSuchElementException e) {
            // expected
        }
    }
}
