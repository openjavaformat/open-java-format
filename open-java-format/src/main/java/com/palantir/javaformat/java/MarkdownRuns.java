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
import com.google.common.collect.DiscreteDomain;
import com.google.common.collect.Range;
import com.palantir.javaformat.Input;
import com.palantir.javaformat.Newlines;
import java.util.ArrayList;
import java.util.Collection;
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

    /**
     * The runs of {@code ///} lines among the comments of {@code input}, as the formatter reads them. A line of the
     * header of a JBang script, such as the shell line {@code ///usr/bin/env jbang "$0" "$@" ; exit $?}, stays as
     * written and is not Markdown to the formatter: it is no line of a run, and the run after it starts with the next
     * line, see {@link LineComment#isJBangHeader}. javac reads the shell line as the first line of that run, and so
     * does {@link #of(String, Iterable)}, which the imports follow.
     */
    static List<List<Line>> of(JavaInput input) {
        var firstTokenIndex = input.getTokens().get(0).getTok().getIndex();
        return of(
                input.getText(),
                commentToks(input),
                (tok, lineIndex, line) ->
                        new LineComment(line.text()).isJBangHeader(tok.getIndex(), lineIndex, firstTokenIndex));
    }

    /**
     * {@code characterRanges}, the ranges of {@code input} to format, with each run of {@code ///} lines that one of
     * them touches added in whole. Whether a line of a run gets a blank after its slashes depends on the other lines of
     * the run, see {@link JavaCommentsHelper#addMissingSpaces(List)}, and the lines of a trailing comment's run belong
     * to two tokens, the one the comment trails and the next: formatting one part of the run would move it relative to
     * the other part.
     */
    static List<Range<Integer>> wholeRuns(JavaInput input, Collection<Range<Integer>> characterRanges) {
        var result = new ArrayList<Range<Integer>>(characterRanges);
        for (var run : of(input)) {
            var span =
                    Range.closedOpen(run.get(0).start(), run.get(run.size() - 1).end());
            for (var range : characterRanges) {
                var canonical = range.canonical(DiscreteDomain.integers());
                // An empty range formats the line under the cursor, see JavaInput.characterRangeToTokenRange.
                var touched = canonical.isEmpty()
                        ? Range.closedOpen(canonical.lowerEndpoint(), canonical.lowerEndpoint() + 1)
                        : canonical;
                if (touched.isConnected(span) && !touched.intersection(span).isEmpty()) {
                    result.add(span);
                    break;
                }
            }
        }
        return result;
    }

    /**
     * The runs of {@code ///} lines among the comments of {@code input} as javac reads them, the shell line of a JBang
     * script included, see {@link #of(JavaInput)}.
     */
    static List<List<Line>> asJavacReadsThem(JavaInput input) {
        return of(input.getText(), commentToks(input));
    }

    /** The comment toks and the other non-token toks of {@code input}, in their order. */
    private static List<Input.Tok> commentToks(JavaInput input) {
        var toks = new ArrayList<Input.Tok>();
        for (var token : input.getTokens()) {
            toks.addAll(token.getToksBefore());
            toks.addAll(token.getToksAfter());
        }
        return toks;
    }

    /** The runs of {@code ///} lines among {@code toks}, toks of {@code text} in their order, as javac reads them. */
    static List<List<Line>> of(String text, Iterable<? extends Input.Tok> toks) {
        return of(text, toks, (tok, lineIndex, line) -> false);
    }

    /** Which lines of the comment toks are left out of the runs. */
    private interface LeftOut {
        boolean test(Input.Tok tok, int lineIndex, Line line);
    }

    private static List<List<Line>> of(String text, Iterable<? extends Input.Tok> toks, LeftOut leftOut) {
        var runs = new ArrayList<List<Line>>();
        var run = new ArrayList<Line>();
        for (var tok : toks) {
            if (!tok.isSlashSlashComment()) {
                continue;
            }
            var lines = lines(tok);
            for (var i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                // A line that is not added, as one that is not a `///` line, ends the run: the next one no longer
                // follows it.
                if (!run.isEmpty() && !follows(text, run.get(run.size() - 1), line)) {
                    runs.add(run);
                    run = new ArrayList<>();
                }
                if (line.text().startsWith(MarkdownLineBreaks.PREFIX) && !leftOut.test(tok, i, line)) {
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
