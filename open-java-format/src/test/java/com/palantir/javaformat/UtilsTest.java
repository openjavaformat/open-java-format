/*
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

import com.google.common.collect.Range;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/** Tests {@link Utils}. */
@Execution(ExecutionMode.CONCURRENT)
final class UtilsTest {

    private static final Range<Integer> SPAN = Range.closedOpen(10, 20);

    @Test
    void addsTheSpansThatARangeTouches() {
        var other = Range.closedOpen(30, 40);

        assertThat(Utils.withWholeSpans(List.of(Range.closedOpen(19, 25)), List.of(SPAN, other)))
                .containsExactly(Range.closedOpen(19, 25), SPAN);
        assertThat(Utils.withWholeSpans(List.of(Range.closed(5, 10)), List.of(SPAN, other)))
                .containsExactly(Range.closed(5, 10), SPAN);
    }

    @Test
    void leavesOutTheSpansNextToARange() {
        var ranges = List.of(Range.closedOpen(5, 10), Range.closedOpen(20, 25));

        assertThat(Utils.withWholeSpans(ranges, List.of(SPAN))).isEqualTo(ranges);
    }

    /** An empty range is a cursor, which stands before the character at its position. */
    @Test
    void addsTheSpanAroundACursor() {
        var before = Range.closedOpen(10, 10);
        var after = Range.closedOpen(20, 20);

        assertThat(Utils.withWholeSpans(List.of(before), List.of(SPAN))).containsExactly(before, SPAN);
        assertThat(Utils.withWholeSpans(List.of(after), List.of(SPAN))).containsExactly(after);
    }
}
