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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.common.collect.Streams;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

final class NewlinesTest {
    @Test
    void lineEndStopsAtTheFirstBreakInsideTheRange() {
        var text = "\na\r\nb\nc\rd";
        assertThat(Newlines.lineEnd(text, 1, 9)).isEqualTo(2);
        assertThat(Newlines.lineEnd(text, 4, 9)).isEqualTo(5);
        assertThat(Newlines.lineEnd(text, 6, 9)).isEqualTo(7);
        assertThat(Newlines.lineEnd(text, 2, 4)).isEqualTo(2);
        assertThat(Newlines.lineEnd(text, 8, 9)).isEqualTo(9);
    }

    @Test
    void lineEndDoesNotReadPastTheToken() {
        var text = "/// first   \n/// second";
        assertThat(Newlines.lineEnd(text, 0, 9)).isEqualTo(9);
        assertThat(Newlines.lineEnd(text, 4, 4)).isEqualTo(4);
    }

    @Test
    void lineEndRejectsAnInvalidRangeEvenWhenTheFirstCharacterIsABreak() {
        assertThatThrownBy(() -> Newlines.lineEnd("\n", 0, 2)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void cursorStaysInsideItsRangeEvenWhenTheLimitSplitsCrLf() {
        var lines = new Newlines.LineCursor("x\na\r\nb\r\noutside", 2, 7);
        assertThat(lines.start()).isEqualTo(2);
        assertThat(lines.end()).isEqualTo(3);
        assertThat(lines.hasNextLine()).isTrue();
        lines.advance();
        assertThat(lines.start()).isEqualTo(5);
        assertThat(lines.end()).isEqualTo(6);
        lines.advance();
        assertThat(lines.start()).isEqualTo(7);
        assertThat(lines.end()).isEqualTo(7);
        assertThat(lines.hasNextLine()).isFalse();
    }

    @Test
    void emptyLinesHaveOffsetsButThereIsNoLineAfterATerminalBreak() {
        assertThat(elements(Newlines.lineOffsetIterator(""))).containsExactly(0);
        assertThat(elements(Newlines.lineIterator(""))).isEmpty();
        assertThat(elements(Newlines.lineOffsetIterator("\r\n\n"))).containsExactly(0, 2, 3);
        assertThat(elements(Newlines.lineIterator("\r\n\n"))).containsExactly("\r\n", "\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r", "\r\n"})
    void theFirstBreakDeterminesTheSeparatorAndTheNextLineStart(String separator) {
        var input = "a" + separator + "b\n";
        assertThat(Newlines.guessLineSeparator(input)).isEqualTo(separator);
        assertThat(Newlines.containsBreaks(input)).isTrue();
        assertThat(Newlines.firstBreak(input)).isEqualTo(1 + separator.length());
    }

    @Test
    void noLineBreak() {
        assertThat(Newlines.guessLineSeparator("abc")).isEqualTo("\n");
        assertThat(Newlines.containsBreaks("abc")).isFalse();
        assertThat(Newlines.firstBreak("abc")).isEqualTo(-1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r", "\r\n"})
    void offsets(String separator) {
        var text = "foo" + separator + "bar";
        var width = 3 + separator.length();
        assertThat(elements(Newlines.lineOffsetIterator(text))).containsExactly(0, width);
        assertThat(elements(Newlines.lineOffsetIterator(text + separator))).containsExactly(0, width, 2 * width);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r", "\r\n"})
    void lines(String separator) {
        var text = "foo" + separator + "bar";
        assertThat(elements(Newlines.lineIterator(text))).containsExactly("foo" + separator, "bar");
        assertThat(elements(Newlines.lineIterator(text + separator)))
                .containsExactly("foo" + separator, "bar" + separator);
    }

    private static <T> List<T> elements(Iterator<T> iterator) {
        var elements = Streams.stream(iterator).toList();
        assertThatThrownBy(iterator::next).isInstanceOf(NoSuchElementException.class);
        return elements;
    }
}
