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

import com.google.common.base.CharMatcher;
import com.palantir.javaformat.Input;
import com.palantir.javaformat.Newlines;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The {@code ///} comments of an input, each a run of {@code ///} lines. javac reads such a run as one comment from JDK
 * 23 on: the lines that follow one another, with only blanks before their slashes, as in {@code JavaTokenizer}; a line
 * with more slashes belongs to the run too. Before JDK 23 javac hands each line over as a comment of its own, and from
 * 23 on {@link JavaInput} splits a run after code into its lines, so the runs are put together here from the lines of
 * the comment toks, whatever their shape: the formatter then reads the same comments on every JDK.
 */
final class MarkdownRuns {

    /**
     * A line of a line comment tok: where its slashes start in the input, where it ends before its line break, and its
     * text from the slashes on.
     */
    record Line(int start, int end, String text) {}

    /** Between two lines of one {@code ///} comment, javac allows a line break and blanks before the slashes. */
    private static final Pattern LINE_BREAK = Pattern.compile("(?:\\r\\n|\\r|\\n)[ \\t\\f]*");

    private MarkdownRuns() {}

    /** The runs of {@code ///} lines among {@code toks}, toks of {@code text} in their order. */
    static List<List<Line>> of(String text, Iterable<? extends Input.Tok> toks) {
        var runs = new ArrayList<List<Line>>();
        var run = new ArrayList<Line>();
        for (var tok : toks) {
            if (!tok.isSlashSlashComment()) {
                continue;
            }
            for (var line : lines(tok)) {
                // A line that is not a `///` line is not added, and the next one no longer follows the run.
                if (!run.isEmpty() && !follows(text, run.get(run.size() - 1), line)) {
                    runs.add(run);
                    run = new ArrayList<>();
                }
                if (line.text().startsWith(MarkdownLineBreaks.PREFIX)) {
                    run.add(line);
                }
            }
        }
        if (!run.isEmpty()) {
            runs.add(run);
        }
        return runs;
    }

    /** The lines of {@code tok}, a line comment: one, or from JDK 23 on all the lines of a run. */
    static List<Line> lines(Input.Tok tok) {
        var lines = new ArrayList<Line>();
        var lineStart = tok.getPosition();
        for (var it = Newlines.lineIterator(tok.getOriginalText()); it.hasNext(); ) {
            var line = it.next();
            var lineBreak = Newlines.getLineEnding(line);
            var withoutBreak = lineBreak == null ? line : line.substring(0, line.length() - lineBreak.length());
            var indentation = Math.max(0, CharMatcher.whitespace().negate().indexIn(withoutBreak));
            lines.add(new Line(
                    lineStart + indentation, lineStart + withoutBreak.length(), withoutBreak.substring(indentation)));
            lineStart += line.length();
        }
        return lines;
    }

    /** Whether {@code line} starts on the line after {@code previous}, with only blanks before it. */
    private static boolean follows(String text, Line previous, Line line) {
        var gapStart = previous.end();
        var gapEnd = line.start();
        return LINE_BREAK.matcher(text).region(gapStart, gapEnd).matches();
    }
}
