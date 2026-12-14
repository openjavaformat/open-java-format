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

package com.palantir.javaformat.java;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Tests the Markdown rules of {@link MarkdownLineBreaks} that the tests of the wrapper do not reach. */
final class MarkdownLineBreaksTest {

    @Test
    void aContinuationKeepsTheIndentationOfItsLine() {
        assertThat(MarkdownLineBreaks.continuation("///     a b", "///     a".length()))
                .isEqualTo("///     b");
        assertThat(MarkdownLineBreaks.continuation("/// a  \tb", "/// a".length()))
                .isEqualTo("/// b");
        assertThat(MarkdownLineBreaks.continuation("///\ta b", "///\ta".length()))
                .isEqualTo("///\tb");
        // A no-break space is not where the line breaks, and it stays.
        assertThat(MarkdownLineBreaks.continuation("/// a  b", "/// a".length()))
                .isEqualTo("///  b");
    }
}
