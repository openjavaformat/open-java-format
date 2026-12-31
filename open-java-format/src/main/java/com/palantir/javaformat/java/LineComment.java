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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** A single line of a slash comment, without its source indentation. */
final class LineComment {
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

    // A `//` line comment whose first word is a path: the command a shell runs.
    private static final Pattern SHELL_COMMAND = Pattern.compile("//+[^\\s/]+/");

    // The first word of a shell line of three slashes or more: a path to `env`, such as `usr/bin/env`.
    private static final Pattern ENV_PATH = Pattern.compile("(?:[^\\s/]+/)+env");

    // The arguments that a shell line of three slashes or more passes on: the script and the arguments it got.
    private static final Set<String> SHELL_ARGUMENTS = Set.of("$0", "$@");

    // Unicode whitespace counts as a space already. IDE markers must follow the slashes directly.
    private static final Pattern KEEP_AFTER_SLASHES = Pattern.compile("(?U:\\s)|noinspection|\\$NON-NLS-\\d+\\$");

    private final String text;
    private final String prefix;
    private final @Nullable MarkdownLineBreaks markdown;

    LineComment(String text) {
        this(text, text.substring(0, prefixLength(text)));
    }

    private LineComment(String text, String prefix) {
        this.text = text;
        this.prefix = prefix;
        markdown = prefix.equals(MarkdownLineBreaks.PREFIX) ? new MarkdownLineBreaks(text) : null;
    }

    static int prefixLength(String text) {
        var length = 0;
        while (length < text.length() && text.charAt(length) == '/') {
            length++;
        }
        return length;
    }

    String text() {
        return text;
    }

    boolean isJBangDirective() {
        var matcher = JBANG_DIRECTIVE.matcher(text);
        return matcher.lookingAt() && (matcher.group(1) != null || JBANG_DIRECTIVE_NAMES.contains(matcher.group(2)));
    }

    /**
     * Whether this line, if it is the first line of the file, is the command a shell runs. A line of three slashes or
     * more is Markdown in a {@code ///} comment, so it is a shell line only when its first word is a path to
     * {@code env} and it passes on {@code $0} and {@code $@}, each maybe in quotes: the shell line of a JBang script,
     * {@code ///usr/bin/env jbang "$0" "$@" ; exit $?}, or of one that the java launcher runs (JEP 330),
     * {@code ///usr/bin/env java --source 21 "$0" "$@" ; exit $?}. A first line such as {@code ///I/O helpers.} is
     * Markdown. A {@code //} line is one whose first word is a path, such as
     * {@code //usr/bin/env jbang "$0" "$@" ; exit $?}.
     */
    boolean isShellCommand() {
        if (prefix.length() < MarkdownLineBreaks.PREFIX.length()) {
            return SHELL_COMMAND.matcher(text).lookingAt();
        }
        var words = text.substring(prefix.length()).split("\\s+", -1);
        if (!ENV_PATH.matcher(words[0]).matches()) {
            return false;
        }
        var arguments = new HashSet<String>();
        for (var word : words) {
            arguments.add(CharMatcher.anyOf("\"';").trimFrom(word));
        }
        return arguments.containsAll(SHELL_ARGUMENTS);
    }

    /**
     * Whether this line, line {@code lineIndex} of the comment tok with index {@code tokIndex}, belongs to the header of
     * a JBang script, which stays as written: a directive before the first line of code, the token with index
     * {@code firstTokenIndex}, or the shell line, the first line of the file. JBang reads the directives of a script,
     * such as {@code //DEPS info.picocli:picocli:4.7.6}, from the line comments before its first line of code, and a
     * shell runs the first line, {@code ///usr/bin/env jbang "$0" "$@" ; exit $?}, when the file is executed, as it runs
     * {@code ///usr/bin/env java --source 21 "$0" "$@" ; exit $?} for the java launcher, see {@link #isShellCommand}. A
     * space after the slashes or a wrapped line breaks both. Each line is checked by itself: from JDK 23 on, javac puts the
     * shell line in one tok with the {@code ///} lines after it, and on every JDK {@link JavaInput} can join aligned
     * line comments after a block comment into one tok. Such a line is not Markdown to the formatter, see
     * {@link MarkdownRuns#of(JavaInput)}.
     *
     * @see <a href="https://www.jbang.dev/documentation/jbang/latest/script-directives.html">JBang script directives</a>
     */
    boolean isJBangHeader(int tokIndex, int lineIndex, int firstTokenIndex) {
        if (tokIndex >= firstTokenIndex) {
            return false;
        }
        return isJBangDirective() || (tokIndex == 0 && lineIndex == 0 && isShellCommand());
    }

    LineComment withMissingSpace() {
        var length = prefix.length();
        if (length < 2
                || length == text.length()
                || KEEP_AFTER_SLASHES
                        .matcher(text)
                        .region(length, text.length())
                        .lookingAt()) {
            return this;
        }
        return new LineComment(prefix + " " + text.substring(length), prefix);
    }

    /**
     * This line with each tab replaced by blanks up to the next multiple of four columns, so that the layout and the
     * wrap measure the columns the comment takes (#395), and then with the missing space after its slashes. The columns
     * count from the slashes, so code that was commented out keeps its indentation wherever the comment goes on its
     * line. The missing space comes last: added first, it would push some tabs to the next multiple of four and not
     * others, and columns that the tabs aligned in comments one above the other would no longer line up. The tabs of a
     * {@code ///} line stay: javadoc reads it as Markdown, where a tab can make a line code, and code keeps its tabs.
     */
    LineComment normalized() {
        var line = markdown != null || text.indexOf('\t') < 0
                ? this
                : new LineComment(MarkdownLineBreaks.expandTabs(text), prefix);
        return line.withMissingSpace();
    }

    /**
     * Appends the line, wrapped, to {@code result}, the lines of the comment tok so far, with the slashes and the
     * spacing after them as it has them: the caller adds the missing space and replaces the tabs first, by
     * {@link #normalized} or, for a line of a run of {@code ///} lines, by the rule for the run, see
     * {@link JavaCommentsHelper#addMissingSpaces(List)}.
     */
    void wrapAsWritten(List<String> result, int width) {
        var line = this;
        // Eclipse reads the markers only on the line of their literal.
        if (NonNlsMarkers.isMarkersOnly(line.text)) {
            result.add(line.text);
            return;
        }
        while (line.text.length() > width) {
            var index = line.lastBreak(width);
            if (index < 0) {
                break;
            }
            result.add(line.text.substring(0, index));
            // On a `///` line, the rest keeps the indentation that javadoc removes from the lines of a comment.
            var rest = markdown != null
                    ? MarkdownLineBreaks.continuation(line.text, index)
                    : prefix + line.text.substring(index);
            line = new LineComment(rest, prefix);
        }
        result.add(line.text);
    }

    // Leave the slashes and the first word on the line, with the blanks between them, which are the indentation of the
    // word. A Markdown heading or table row never wraps.
    private int breakStart() {
        if (markdown == null) {
            var word = CharMatcher.whitespace().negate().indexIn(text, prefix.length());
            return word < 0 ? text.length() : word + 1;
        }
        return markdown.mayWrap() ? markdown.contentStart() + 1 : text.length();
    }

    /** The index of the first whitespace at which the line can be wrapped, or its length if there is none. */
    int firstBreak() {
        for (var i = breakStart(); i < text.length(); i++) {
            if (mayBreakAt(i)) {
                return i;
            }
        }
        return text.length();
    }

    /**
     * The index of the last whitespace up to {@code limit} at which the line can be wrapped, or -1 if there is
     * none.
     */
    int lastBreak(int limit) {
        var start = breakStart();
        for (var i = limit; i >= start; i--) {
            if (mayBreakAt(i)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether the line can be wrapped at {@code index}: at whitespace, but not at a no-break space such as U+00A0,
     * which is there to keep the words on either side of it on one line. On a {@code ///} line, which is
     * Markdown, the wrap must not change what javadoc makes of the line either, see
     * {@link MarkdownLineBreaks#mayBreakAt}.
     */
    boolean mayBreakAt(int index) {
        return CharMatcher.breakingWhitespace().matches(text.charAt(index))
                && (markdown == null || markdown.mayBreakAt(index));
    }
}
