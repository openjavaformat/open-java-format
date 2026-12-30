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

package com.palantir.javaformat.doc;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.common.collect.Range;
import com.palantir.javaformat.Indent;
import com.palantir.javaformat.Input;
import com.palantir.javaformat.OpenOp;
import com.palantir.javaformat.java.JavaInput;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The range of a {@link Doc} is closed-open, whichever doc it is: {@code JavaOutput} takes its upper endpoint for the
 * index of the next token, and {@link Level} joins the ranges of its docs as they are.
 */
final class DocRangeTest {

    private Input input;

    @BeforeEach
    void parse() throws Exception {
        // The indices: a 0, the comment 1, = 2, b 3, ; 4.
        input = new JavaInput("a /* c */ = b;");
    }

    @Test
    void tokenIsTheClosedOpenRangeOfItsIndex() {
        assertThat(token(2).range()).isEqualTo(Range.closedOpen(3, 4));
    }

    @Test
    void commentIsTheClosedOpenRangeOfItsIndex() {
        assertThat(comment().range()).isEqualTo(Range.closedOpen(1, 2));
    }

    @Test
    void levelSpansItsDocsAndSkipsTheOnesWithoutTokens() {
        var level = level(
                NonBreakingSpace.make(), token(0), comment(), ReservedWidth.make(1), token(2), Break.makeForced());

        assertThat(level.range()).isEqualTo(Range.closedOpen(0, 4));
    }

    @Test
    void levelSpansTheLevelsInIt() {
        var level = level(level(token(0)), level(), level(token(1), token(2)));

        assertThat(level.range()).isEqualTo(Range.closedOpen(0, 4));
    }

    @Test
    void levelWithoutTokensIsEmpty() {
        assertThat(level(NonBreakingSpace.make(), level()).range().isEmpty()).isTrue();
    }

    private Doc token(int number) {
        return (Token) Token.make(
                input.getTokens().get(number), Token.RealOrImaginary.REAL, Indent.Const.ZERO, Optional.empty());
    }

    private Doc comment() {
        var a = input.getTokens().get(0);

        return Comment.make(a.getToksAfter().stream()
                .filter(Input.Tok::isComment)
                .findFirst()
                .orElseThrow());
    }

    private static Level level(Doc... docs) {
        var level = Level.make((OpenOp) OpenOp.make(Indent.Const.ZERO));
        for (var doc : docs) {
            level.add(doc);
        }

        return level;
    }
}
