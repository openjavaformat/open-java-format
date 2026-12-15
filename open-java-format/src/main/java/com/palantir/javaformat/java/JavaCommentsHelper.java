/*
 * Copyright 2015 Google Inc.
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

package com.palantir.javaformat.java;

import com.google.common.base.CharMatcher;
import com.palantir.javaformat.CommentsHelper;
import com.palantir.javaformat.Input.Tok;
import com.palantir.javaformat.Newlines;
import com.palantir.javaformat.java.javadoc.JavadocFormatter;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** {@code JavaCommentsHelper} extends {@link CommentsHelper} to rewrite Java comments. */
public final class JavaCommentsHelper implements CommentsHelper {

    private final String lineSeparator;
    private final JavaFormatterOptions options;

    /** Comments are numbered along with tokens, so the comments before the first line of code have smaller indices. */
    private final int firstTokenIndex;

    @Nullable
    private final JavadocFormatter javadocFormatter;

    /** Where the {@code ///} lines that javadoc keeps as written start in the input, see {@link #verbatimLines}. */
    private final Set<Integer> verbatimLineStarts = new HashSet<>();

    /**
     * The {@code ///} lines of the input by where they start, as they are written with the missing space after their
     * slashes, see {@link #addMissingSpaces(List)}.
     */
    private final Map<Integer, String> spacedRunLines = new HashMap<>();

    public JavaCommentsHelper(JavaInput javaInput, JavaFormatterOptions options) {
        this.lineSeparator = javaInput.getLineSeparator();
        this.options = options;
        this.firstTokenIndex = javaInput.getTokens().get(0).getTok().getIndex();
        this.javadocFormatter = options.formatJavadoc() ? new JavadocFormatter(options.maxLineLength()) : null;
        for (var run : markdownRuns(javaInput)) {
            addRun(run);
        }
    }

    @Override
    public String rewrite(Tok tok, int maxWidth, int column0) {
        if (!tok.isComment()) {
            return tok.getOriginalText();
        }
        String text = tok.getOriginalText();
        if (javadocFormatter != null && tok.isJavadocComment()) {
            text = javadocFormatter.formatJavadoc(text, column0);
        }
        List<String> lines = new ArrayList<>();
        Iterator<String> it = Newlines.lineIterator(text);
        while (it.hasNext()) {
            lines.add(CharMatcher.whitespace().trimTrailingFrom(it.next()));
        }
        if (tok.isSlashSlashComment()) {
            if (isJBangHeaderLine(tok)) {
                return lines.get(0);
            }
            return indentLineComments(lines, verbatimLines(tok), spacedLines(tok), column0);
        } else if (javadocShaped(lines)) {
            return indentJavadoc(lines, column0);
        } else {
            return preserveIndentation(lines, column0);
        }
    }

    // For non-javadoc-shaped block comments, shift the entire block to the correct
    // column, but do not adjust relative indentation.
    private String preserveIndentation(List<String> lines, int column0) {
        StringBuilder builder = new StringBuilder();

        // find the leftmost non-whitespace character in all trailing lines
        int startCol = -1;
        for (int i = 1; i < lines.size(); i++) {
            int lineIdx = CharMatcher.whitespace().negate().indexIn(lines.get(i));
            if (lineIdx >= 0 && (startCol == -1 || lineIdx < startCol)) {
                startCol = lineIdx;
            }
        }

        // output the first line at the current column
        builder.append(lines.get(0));

        // output all trailing lines with plausible indentation
        for (int i = 1; i < lines.size(); ++i) {
            builder.append(lineSeparator).append(" ".repeat(column0));
            // check that startCol is valid index, e.g. for blank lines
            if (lines.get(i).length() >= startCol) {
                builder.append(lines.get(i).substring(startCol));
            } else {
                builder.append(lines.get(i));
            }
        }
        return builder.toString();
    }

    // Wraps and re-indents line comments. A line that ends where the comment was wrapped can end in a Unicode space
    // such as U+00A0, which String.trim() keeps and the next run's trimTrailingFrom drops, so it goes here already.
    private String indentLineComments(List<String> lines, BitSet verbatim, List<@Nullable String> spaced, int column0) {
        lines = wrapLineComments(lines, verbatim, spaced, column0);
        StringBuilder builder = new StringBuilder();
        builder.append(CharMatcher.whitespace().trimFrom(lines.get(0)));
        String indentString = " ".repeat(column0);
        for (int i = 1; i < lines.size(); ++i) {
            builder.append(lineSeparator)
                    .append(indentString)
                    .append(CharMatcher.whitespace().trimFrom(lines.get(i)));
        }
        return builder.toString();
    }

    // JBang reads the directives of a script, such as `//DEPS info.picocli:picocli:4.7.6`, from the line comments
    // before its first line of code, and a shell runs the first line, `///usr/bin/env jbang "$0" "$@" ; exit $?`, when
    // the file is executed. A space after the slashes or a wrapped line breaks both, so these lines stay as written.
    // https://www.jbang.dev/documentation/jbang/latest/script-directives.html
    private boolean isJBangHeaderLine(Tok tok) {
        if (tok.getIndex() >= firstTokenIndex) {
            return false;
        }
        String text = tok.getOriginalText();
        boolean firstLine = tok.getIndex() == 0;
        return isJBangDirective(text)
                || (firstLine && SHELL_COMMAND.matcher(text).lookingAt());
    }

    // The directive names JBang knows, from dev.jbang.source.parser.Directives.Names.
    private static final Set<String> JBANG_DIRECTIVE_NAMES = Set.of(
            "CDS",
            "COMPILE_OPTIONS",
            "DEPS",
            "DESCRIPTION",
            "DOCS",
            "FILES",
            "GAV",
            "GROOVY",
            "JAVA",
            "JAVAAGENT",
            "JAVAC_OPTIONS",
            "JAVA_OPTIONS",
            "KOTLIN",
            "MAIN",
            "MANIFEST",
            "MODULE",
            "NATIVE_OPTIONS",
            "NOINTEGRATIONS",
            "PREVIEW",
            "REPOS",
            "RUNTIME_OPTIONS",
            "SOURCES");

    // JBang's syntax: the name right after the slashes, then whitespace or the end of the line. A name with a prefix,
    // such as Quarkus's `//Q:CONFIG`, belongs to a build integration, so it is kept whatever follows the prefix.
    private static final Pattern JBANG_DIRECTIVE = Pattern.compile("//([A-Z]+:)?([A-Z_]+)(?=\\s|$)");

    // A line comment whose first word is a path: the command a shell runs.
    private static final Pattern SHELL_COMMAND = Pattern.compile("//+[^\\s/]+/");

    private static boolean isJBangDirective(String text) {
        Matcher matcher = JBANG_DIRECTIVE.matcher(text);
        return matcher.lookingAt() && (matcher.group(1) != null || JBANG_DIRECTIVE_NAMES.contains(matcher.group(2)));
    }

    // With UNICODE_CHARACTER_CLASS, \s also matches a Unicode space such as U+00A0 or U+3000, which is a space
    // already. Without it a wrap at U+3000 left a line starting `//` and that space, which the next run padded.
    private static final Pattern LINE_COMMENT_MISSING_SPACE_PREFIX =
            Pattern.compile("^(//+)[^\\s/]", Pattern.UNICODE_CHARACTER_CLASS);

    // Preserve special `//noinspection` and `//$NON-NLS-x$` comments used by IDEs, which cannot
    // contain leading spaces.
    private static final Pattern LINE_COMMENT_NO_SPACE_PREFIX =
            Pattern.compile("^//+(noinspection|\\$NON-NLS-\\d+\\$)");

    /**
     * Adds the missing space after the slashes of a line comment: {@code //foo} becomes {@code // foo}. Any Unicode
     * space counts as one, so a no-break space after the slashes is kept as it is. The IDE markers
     * {@code //noinspection} and {@code //$NON-NLS-n$} stay as written, since their tools recognise them only without
     * the space. A run of {@code ///} lines gets the space by {@link #addMissingSpaces(List)} instead.
     */
    public static String addMissingSpace(String line) {
        var matcher = LINE_COMMENT_MISSING_SPACE_PREFIX.matcher(line);
        if (matcher.find() && !LINE_COMMENT_NO_SPACE_PREFIX.matcher(line).find()) {
            var length = matcher.group(1).length();
            return "/".repeat(length) + " " + line.substring(length);
        }
        return line;
    }

    /**
     * The lines of {@code run}, a run of {@code ///} lines from their slashes on, with the missing space added after the
     * slashes. Javadoc removes the indentation that all lines of the comment share before it reads the Markdown, so a
     * blank added to some lines only would change the indentation of the others relative to them: a line indented by
     * four blanks under a {@code ///text} line would lose its code block when that line became {@code /// text}. So
     * when a line lacks the blank, as {@link #addMissingSpace} sees it, every line with text gets one right after its
     * three slashes, a line that has one already too, and javadoc reads the same comment.
     *
     * <p>A line with more slashes is a line of the comment too, which javadoc shows with a slash in front, so it holds
     * the shared indentation at none. A blank after all its slashes would change its text, and one after its first three
     * would turn a line of slashes into {@code /// ///}: a run with such a line stays as written. A run of such lines
     * only is not Markdown, and each of its lines gets the space by {@link #addMissingSpace}, as a {@code //} comment's.
     */
    static List<String> addMissingSpaces(List<String> run) {
        var markdown = false;
        var moreSlashes = false;
        var lacking = false;
        for (var line : run) {
            if (line.startsWith(MarkdownLineBreaks.PREFIX)) {
                var slash = line.startsWith("/", MarkdownLineBreaks.PREFIX.length());
                moreSlashes |= slash;
                markdown |= !slash;
            }
            lacking |= !addMissingSpace(line).equals(line);
        }
        var result = new ArrayList<String>();
        for (var line : run) {
            if (!markdown) {
                result.add(addMissingSpace(line));
            } else if (!moreSlashes && lacking && hasText(line)) {
                result.add(line.substring(0, MarkdownLineBreaks.PREFIX.length())
                        + " "
                        + line.substring(MarkdownLineBreaks.PREFIX.length()));
            } else {
                result.add(line);
            }
        }
        return result;
    }

    /** Whether {@code line}, a {@code ///} line, has text after its slashes. */
    private static boolean hasText(String line) {
        return CharMatcher.whitespace().negate().indexIn(line, MarkdownLineBreaks.PREFIX.length()) >= 0;
    }

    /**
     * {@code text}, a line comment tok, with the missing space added after the slashes of its lines as {@link #rewrite}
     * adds it, see {@link #addMissingSpaces(List)}: this is the flat text of the comment, which a level that fits on one
     * line is written from without calling {@code rewrite}, and whose first line the layout measures. A tok that spans
     * lines holds a whole run of {@code ///} lines, as javac 23 and later read it, or lines that continue a trailing
     * comment in its column.
     */
    public static String addMissingSpaces(String text) {
        var lines = new ArrayList<String>();
        var comments = new ArrayList<String>();
        for (var it = Newlines.lineIterator(text); it.hasNext(); ) {
            var line = it.next();
            lines.add(line);
            comments.add(CharMatcher.whitespace().trimLeadingFrom(line));
        }
        var written = addMissingSpaces(comments);
        var result = new StringBuilder();
        for (var i = 0; i < lines.size(); i++) {
            var indentation = lines.get(i).length() - comments.get(i).length();
            result.append(lines.get(i).substring(0, indentation)).append(written.get(i));
        }
        return result.toString();
    }

    static String lineCommentPrefix(String line) {
        int prefixLength = 0;
        while (prefixLength < line.length() && line.charAt(prefixLength) == '/') {
            prefixLength++;
        }
        return "/".repeat(prefixLength);
    }

    /**
     * The length of what stays on the first line of a line comment however it is wrapped: the slashes and the first
     * word, and of a {@code ///} line whatever else {@link MarkdownLineBreaks} keeps with them. It is where
     * {@link #wrapLineComments} would break the line first. Only the first line of {@code text} counts: from JDK 23
     * on, a run of {@code ///} lines after code is a single comment.
     */
    public static int firstWordLength(String text) {
        var lineEnd = CharMatcher.anyOf("\r\n").indexIn(text);
        var line = lineEnd < 0 ? text : text.substring(0, lineEnd);
        return new LineCommentBreaks(line).first();
    }

    /** Where a line comment can be wrapped: at whitespace after its slashes and its first word. */
    static final class LineCommentBreaks {
        private final String line;

        /** Where a {@code ///} line, which is Markdown, can be wrapped; {@code null} for any other line comment. */
        private final @Nullable MarkdownLineBreaks markdown;

        /**
         * The first index at which the line can be wrapped: after its slashes and its first word, and on a {@code ///}
         * line after the first word that does not start a Markdown block. Past the end of the line if a {@code ///}
         * line is never wrapped, as a heading is not, see {@link MarkdownLineBreaks#mayWrap}.
         */
        private final int start;

        LineCommentBreaks(String line) {
            this.line = line;
            var prefix = lineCommentPrefix(line);
            markdown = prefix.equals(MarkdownLineBreaks.PREFIX) ? new MarkdownLineBreaks(line) : null;
            if (markdown == null) {
                start = prefix.length() + 1;
            } else if (markdown.mayWrap()) {
                start = markdown.contentStart() + 1;
            } else {
                start = line.length();
            }
        }

        /** The index of the first whitespace at which the line can be wrapped, or its length if there is none. */
        int first() {
            for (var i = start; i < line.length(); i++) {
                if (mayBreakAt(i)) {
                    return i;
                }
            }
            return line.length();
        }

        /**
         * The index of the last whitespace up to {@code limit} at which the line can be wrapped, or -1 if there is
         * none.
         */
        int last(int limit) {
            for (var i = limit; i >= start; i--) {
                if (mayBreakAt(i)) {
                    return i;
                }
            }
            return -1;
        }

        /**
         * Whether the line can be wrapped at {@code index}: at whitespace, but not at a no-break space such as U+00A0,
         * which is there to keep the words on either side of it on one line. On a {@code ///} line the continuation
         * line must not start a Markdown block either, see {@link MarkdownLineBreaks#mayBreakAt}.
         */
        boolean mayBreakAt(int index) {
            return CharMatcher.breakingWhitespace().matches(line.charAt(index))
                    && (markdown == null || markdown.mayBreakAt(index));
        }
    }

    /**
     * {@code lines}, the lines of a line comment tok, wrapped, except those set in {@code verbatim}, and with the
     * missing space after the slashes added: the lines of a run of {@code ///} lines as {@code spaced} has them, see
     * {@link #addMissingSpaces(List)}, the others by {@link #addMissingSpace}.
     */
    private List<String> wrapLineComments(
            List<String> lines, BitSet verbatim, List<@Nullable String> spaced, int column0) {
        List<String> result = new ArrayList<>();
        for (var i = 0; i < lines.size(); i++) {
            // From JDK 23 on, javac returns a run of `///` markdown lines as a single comment tok, so
            // every line after the first still carries its source indentation. indentLineComments
            // trims and re-indents all of them, so both the slash prefix and the width budget have to
            // be read from the trimmed text: otherwise the prefix comes back empty and the wrapped
            // remainder is emitted as bare code.
            var line = CharMatcher.whitespace().trimLeadingFrom(lines.get(i));
            var spacedLine = spaced.get(i);
            line = spacedLine != null ? spacedLine : addMissingSpace(line);
            // A line that javadoc keeps as written is not wrapped, see verbatimLines(Tok).
            if (verbatim.get(i) || NonNlsMarkers.isMarkersOnly(line)) {
                // Nor is a run of NON-NLS markers wrapped: Eclipse reads them only on the line of their literal.
                result.add(line);
                continue;
            }
            // Preserve the original slash prefix (e.g. `///` for markdown docstrings) on wrapped lines.
            String prefix = lineCommentPrefix(line);
            while (line.length() + column0 > options.maxLineLength()) {
                var idx = new LineCommentBreaks(line).last(options.maxLineLength() - column0);
                if (idx < 0) {
                    break;
                }
                result.add(line.substring(0, idx));
                line = prefix.equals(MarkdownLineBreaks.PREFIX)
                        ? MarkdownLineBreaks.continuation(line, idx)
                        : prefix + line.substring(idx);
            }
            result.add(line);
        }
        return result;
    }

    /**
     * Which lines of {@code tok}, a line comment, javadoc keeps as written, so that they are not wrapped: those of a
     * code block, for one, see {@link MarkdownLineBreaks#verbatimLines}. Whether a line is code depends on the lines
     * before it, so this is looked up from the runs of {@code ///} lines, see {@link #markdownRuns}.
     */
    private BitSet verbatimLines(Tok tok) {
        var verbatim = new BitSet();
        if (verbatimLineStarts.isEmpty()) {
            return verbatim;
        }
        var lines = commentLines(tok);
        for (var i = 0; i < lines.size(); i++) {
            if (verbatimLineStarts.contains(lines.get(i).start())) {
                verbatim.set(i);
            }
        }
        return verbatim;
    }

    /**
     * The lines of {@code tok}, a line comment, as they are written with the missing space after their slashes, or
     * null for a line that is not in a run of {@code ///} lines. Like {@link #verbatimLines}, this is looked up from the
     * runs, see {@link #markdownRuns}: a blank added to one line of a run depends on the other lines.
     */
    private List<@Nullable String> spacedLines(Tok tok) {
        var spaced = new ArrayList<@Nullable String>();
        for (var line : commentLines(tok)) {
            spaced.add(spacedRunLines.get(line.start()));
        }
        return spaced;
    }

    /** Between two lines of one {@code ///} comment, javac allows a line break and blanks before the slashes. */
    private static final Pattern MARKDOWN_LINE_BREAK = Pattern.compile("(?:\\r\\n|\\r|\\n)[ \\t\\f]*");

    /**
     * The runs of {@code ///} lines of the input. A run of {@code ///} lines is one comment to javac 23 and later: the
     * lines that follow one another, with only blanks before their slashes, as in {@code JavaTokenizer}. A line with
     * more slashes belongs to the run too. What javadoc makes of a line depends on the other lines of its run. From JDK
     * 23 on, javac hands over a run as one comment tok, and before that as one tok per line, so the runs are put
     * together from all comment toks of the input at once, and a line is looked up by where it starts, which is the
     * same either way.
     */
    private static List<List<CommentLine>> markdownRuns(JavaInput input) {
        var text = input.getText();
        var runs = new ArrayList<List<CommentLine>>();
        var run = new ArrayList<CommentLine>();
        for (var token : input.getTokens()) {
            for (var toks : List.of(token.getToksBefore(), token.getToksAfter())) {
                for (var tok : toks) {
                    if (!tok.isSlashSlashComment()) {
                        continue;
                    }
                    for (var line : commentLines(tok)) {
                        // A line that is not a `///` line is not added, and the next one no longer follows the run.
                        if (!run.isEmpty() && !followsRun(text, run, line)) {
                            runs.add(run);
                            run = new ArrayList<>();
                        }
                        if (line.text().startsWith(MarkdownLineBreaks.PREFIX)) {
                            run.add(line);
                        }
                    }
                }
            }
        }
        if (!run.isEmpty()) {
            runs.add(run);
        }
        return runs;
    }

    /** Whether {@code line} starts on the line after the last line of {@code run}, with only blanks before it. */
    private static boolean followsRun(String text, List<CommentLine> run, CommentLine line) {
        var gapStart = run.get(run.size() - 1).end();
        var gapEnd = line.start();
        return MARKDOWN_LINE_BREAK.matcher(text).region(gapStart, gapEnd).matches();
    }

    /**
     * Adds the lines of {@code run} to {@link #spacedRunLines}, as they are written with the missing space after their
     * slashes, and where those that javadoc keeps as written start to {@link #verbatimLineStarts}.
     */
    private void addRun(List<CommentLine> run) {
        var lines = new ArrayList<String>();
        for (var line : run) {
            lines.add(CharMatcher.whitespace().trimTrailingFrom(line.text()));
        }
        // The shell line of a JBang script stays as written, see isJBangHeaderLine, so it does not decide whether the
        // lines after it get a blank.
        var first =
                run.get(0).start() == 0 && SHELL_COMMAND.matcher(lines.get(0)).lookingAt() ? 1 : 0;
        // The lines as wrapLineComments writes them, so that the next run of the formatter reads the same.
        var spaced = addMissingSpaces(lines.subList(first, lines.size()));
        for (var i = first; i < lines.size(); i++) {
            lines.set(i, spaced.get(i - first));
        }
        for (var i = 0; i < run.size(); i++) {
            spacedRunLines.put(run.get(i).start(), lines.get(i));
        }
        var verbatim = MarkdownLineBreaks.verbatimLines(lines);
        for (var i = verbatim.nextSetBit(0); i >= 0; i = verbatim.nextSetBit(i + 1)) {
            verbatimLineStarts.add(run.get(i).start());
        }
    }

    /**
     * A line of a line comment tok: where its slashes start in the input, where it ends before its line break, and its
     * text from the slashes on.
     */
    private record CommentLine(int start, int end, String text) {}

    private static List<CommentLine> commentLines(Tok tok) {
        var lines = new ArrayList<CommentLine>();
        var lineStart = tok.getPosition();
        for (var it = Newlines.lineIterator(tok.getOriginalText()); it.hasNext(); ) {
            var line = it.next();
            var lineBreak = Newlines.getLineEnding(line);
            var withoutBreak = lineBreak == null ? line : line.substring(0, line.length() - lineBreak.length());
            var indentation = Math.max(0, CharMatcher.whitespace().negate().indexIn(withoutBreak));
            lines.add(new CommentLine(
                    lineStart + indentation, lineStart + withoutBreak.length(), withoutBreak.substring(indentation)));
            lineStart += line.length();
        }
        return lines;
    }

    // Remove leading whitespace (trailing was already removed), and re-indent.
    // Add a +1 indent before '*', and add the '*' if necessary.
    private String indentJavadoc(List<String> lines, int column0) {
        StringBuilder builder = new StringBuilder();
        builder.append(lines.get(0).trim());
        int indent = column0 + 1;
        String indentString = " ".repeat(indent);
        for (int i = 1; i < lines.size(); ++i) {
            builder.append(lineSeparator).append(indentString);
            String line = lines.get(i).trim();
            if (!line.startsWith("*")) {
                builder.append("* ");
            }
            builder.append(line);
        }
        return builder.toString();
    }

    // Returns true if the comment looks like javadoc
    private static boolean javadocShaped(List<String> lines) {
        Iterator<String> it = lines.iterator();
        if (!it.hasNext()) {
            return false;
        }
        String first = it.next().trim();
        // if it's actually javadoc, we're done
        if (first.startsWith("/**")) {
            return true;
        }
        // if it's a block comment, check all trailing lines for '*'
        if (!first.startsWith("/*")) {
            return false;
        }
        while (it.hasNext()) {
            if (!it.next().trim().startsWith("*")) {
                return false;
            }
        }
        return true;
    }
}
