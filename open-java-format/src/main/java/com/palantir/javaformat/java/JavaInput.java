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

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.Iterables.getLast;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.MoreObjects;
import com.google.common.base.Suppliers;
import com.google.common.base.Verify;
import com.google.common.collect.DiscreteDomain;
import com.google.common.collect.ImmutableRangeMap;
import com.google.common.collect.Iterators;
import com.google.common.collect.Range;
import com.google.common.collect.RangeMap;
import com.google.common.collect.RangeSet;
import com.google.common.collect.TreeRangeSet;
import com.google.errorprone.annotations.Immutable;
import com.palantir.javaformat.Input;
import com.palantir.javaformat.Newlines;
import com.palantir.javaformat.java.JavacTokens.RawTok;
import com.sun.tools.javac.file.JavacFileManager;
import com.sun.tools.javac.parser.Tokens.TokenKind;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.JCDiagnostic;
import com.sun.tools.javac.util.Log;
import com.sun.tools.javac.util.Log.DeferredDiagnosticHandler;
import com.sun.tools.javac.util.Options;
import com.sun.tools.javac.util.Position;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.DiagnosticListener;
import javax.tools.JavaFileObject;
import javax.tools.JavaFileObject.Kind;
import javax.tools.SimpleJavaFileObject;
import org.jspecify.annotations.Nullable;

/** {@code JavaInput} extends {@link Input} to represent a Java input document. */
public final class JavaInput extends Input {
    /**
     * A {@code JavaInput} is a sequence of {@link Tok}s that cover the Java input. A {@link Tok} is either a token (if
     * {@code isToken()}), or a non-token, which is a comment (if {@code isComment()}) or a newline (if
     * {@code isNewline()}) or a maximal sequence of other whitespace characters (if {@code isSpaces()}). Each
     * {@link Tok} contains a sequence of characters, an index (sequential starting at {@code 0} for tokens and
     * comments, else {@code -1}), and a ({@code 0}-origin) position in the input. The concatenation of the texts of all
     * the {@link Tok}s equals the input. Each Input ends with a token EOF {@link Tok}, with empty text.
     *
     * <p>A {@code /*} comment possibly contains newlines; a {@code //} comment does not contain the terminating newline
     * character, but is followed by a newline {@link Tok}.
     */
    @Immutable
    static final class Tok implements Input.Tok {
        private final int index;
        private final String originalText;
        private final String text;
        private final int position;
        private final int columnI;
        private final boolean isToken;

        @Nullable
        private final TokenKind kind;

        /**
         * The {@code Tok} constructor.
         *
         * @param index its index
         * @param originalText its original text, before removing Unicode escapes
         * @param text its text after removing Unicode escapes
         * @param position its {@code 0}-origin position in the input
         * @param columnI its {@code 0}-origin column number in the input
         * @param isToken whether the {@code Tok} is a token
         * @param kind the token kind
         */
        Tok(
                int index,
                String originalText,
                String text,
                int position,
                int columnI,
                boolean isToken,
                @Nullable TokenKind kind) {
            this.index = index;
            this.originalText = originalText;
            this.text = text;
            this.position = position;
            this.columnI = columnI;
            this.isToken = isToken;
            this.kind = kind;
        }

        @Override
        public int getIndex() {
            return index;
        }

        @Override
        public String getText() {
            return text;
        }

        @Override
        public String getOriginalText() {
            return originalText;
        }

        @Override
        public int length() {
            return originalText.length();
        }

        @Override
        public int getPosition() {
            return position;
        }

        @Override
        public int getColumn() {
            return columnI;
        }

        boolean isToken() {
            return isToken;
        }

        @Override
        public boolean isNewline() {
            return Newlines.isNewline(text);
        }

        @Override
        public boolean isSlashSlashComment() {
            return text.startsWith("//");
        }

        @Override
        public boolean isSlashStarComment() {
            return text.startsWith("/*");
        }

        @Override
        public boolean isJavadocComment() {
            // comments like `/***` are also javadoc, but their formatting probably won't be improved
            // by the javadoc formatter
            return text.startsWith("/**") && text.charAt("/**".length()) != '*' && text.length() > 4;
        }

        @Override
        public boolean isComment() {
            return isSlashSlashComment() || isSlashStarComment();
        }

        @Override
        public String toString() {
            return MoreObjects.toStringHelper(this)
                    .add("index", index)
                    .add("text", text)
                    .add("position", position)
                    .add("columnI", columnI)
                    .add("isToken", isToken)
                    .toString();
        }

        @Nullable
        public TokenKind kind() {
            return kind;
        }
    }

    /**
     * A {@link Token} contains a token {@link Tok} and its associated non-tokens; each non-token {@link Tok} belongs to
     * one {@link Token}. Each {@link Token} has an immutable list of its non-tokens that appear before it, and another
     * list of its non-tokens that appear after it. The concatenation of the texts of all the {@link Token}s'
     * {@link Tok}s, each preceded by the texts of its {@code toksBefore} and followed by the texts of its
     * {@code toksAfter}, equals the input.
     */
    static final class Token implements Input.Token {
        private final Tok tok;
        private final List<Tok> toksBefore;
        private final List<Tok> toksAfter;

        /**
         * Token constructor.
         *
         * @param toksBefore the earlier non-token {link Tok}s assigned to this {@code Token}
         * @param tok this token {@link Tok}
         * @param toksAfter the later non-token {link Tok}s assigned to this {@code Token}
         */
        Token(List<Tok> toksBefore, Tok tok, List<Tok> toksAfter) {
            this.toksBefore = List.copyOf(toksBefore);
            this.tok = tok;
            this.toksAfter = List.copyOf(toksAfter);
        }

        /**
         * Get the token's {@link Tok}.
         *
         * @return the token's {@link Tok}
         */
        @Override
        public Tok getTok() {
            return tok;
        }

        /**
         * Get the earlier {@link Tok}s assigned to this {@code Token}.
         *
         * @return the earlier {@link Tok}s assigned to this {@code Token}
         */
        @Override
        public List<? extends Input.Tok> getToksBefore() {
            return toksBefore;
        }

        /**
         * Get the later {@link Tok}s assigned to this {@code Token}.
         *
         * @return the later {@link Tok}s assigned to this {@code Token}
         */
        @Override
        public List<? extends Input.Tok> getToksAfter() {
            return toksAfter;
        }

        @Override
        public String toString() {
            return MoreObjects.toStringHelper(this)
                    .add("tok", tok)
                    .add("toksBefore", toksBefore)
                    .add("toksAfter", toksAfter)
                    .toString();
        }
    }

    private final String text; // The input.
    private final Supplier<String> lineSeparator = Suppliers.memoize(() -> Newlines.guessLineSeparator(getText()));
    private int kN; // The number of numbered toks (tokens or comments), excluding the EOF.

    private final Map<Integer, Integer> positionToColumnMap; // Map Tok position to column.

    private final List<Token> tokens; // The Tokens for this input.
    private final ImmutableRangeMap<Integer, Token> positionTokenMap; // Map position to Token.

    /** Map from Tok index to the associated Token. */
    private final Token[] kToToken;

    /**
     * Input constructor.
     *
     * @param text the input text
     * @throws FormatterException if the input cannot be parsed
     */
    public JavaInput(String text) throws FormatterException {
        this.text = checkNotNull(text);
        var lines = new ArrayList<String>();
        Newlines.lineIterator(text).forEachRemaining(lines::add);
        setLines(List.copyOf(lines));
        List<Tok> toks = buildToks(text);
        positionToColumnMap = makePositionToColumnMap(toks);
        tokens = buildTokens(toks);
        ImmutableRangeMap.Builder<Integer, Token> tokenLocations = ImmutableRangeMap.builder();
        for (Token token : tokens) {
            Input.Tok end = JavaOutput.endTok(token);
            int upper = end.getPosition();
            if (!end.getText().isEmpty()) {
                upper += end.length() - 1;
            }
            tokenLocations.put(Range.closed(JavaOutput.startTok(token).getPosition(), upper), token);
        }
        positionTokenMap = tokenLocations.build();

        // adjust kN for EOF
        kToToken = new Token[kN + 1];
        for (Token token : tokens) {
            for (Input.Tok tok : token.getToksBefore()) {
                if (tok.getIndex() < 0) {
                    continue;
                }
                kToToken[tok.getIndex()] = token;
            }
            kToToken[token.getTok().getIndex()] = token;
            for (Input.Tok tok : token.getToksAfter()) {
                if (tok.getIndex() < 0) {
                    continue;
                }
                kToToken[tok.getIndex()] = token;
            }
        }
    }

    private static Map<Integer, Integer> makePositionToColumnMap(List<Tok> toks) {
        return toks.stream().collect(Collectors.toUnmodifiableMap(Tok::getPosition, Tok::getColumn));
    }

    /**
     * Get the input text.
     *
     * @return the input text
     */
    @Override
    public String getText() {
        return text;
    }

    @Override
    public Map<Integer, Integer> getPositionToColumnMap() {
        return positionToColumnMap;
    }

    public String getLineSeparator() {
        return lineSeparator.get();
    }

    /** Lex the input and build the list of toks. */
    private List<Tok> buildToks(String text) throws FormatterException {
        List<Tok> toks = buildToks(text, Set.of());
        kN = getLast(toks).getIndex();
        computeRanges(toks);
        return toks;
    }

    /**
     * Lex the input and build the list of toks.
     *
     * @param text the text to be lexed.
     * @param stopTokens a set of tokens which should cause lexing to stop. If one of these is found, the returned list
     *     will include tokens up to but not including that token.
     */
    static List<Tok> buildToks(String text, Set<TokenKind> stopTokens) throws FormatterException {
        return buildToks(text, stopTokens, UnaryOperator.identity());
    }

    /**
     * As {@link #buildToks(String, Set)}, with the tokens that javac lexes {@code text} into passed through
     * {@code lexed} first, so that a test can give them the shape another JDK lexes them into.
     */
    @VisibleForTesting
    static List<Tok> buildToks(String text, Set<TokenKind> stopTokens, UnaryOperator<List<RawTok>> lexed)
            throws FormatterException {
        var stopAt = new HashSet<>(stopTokens);
        stopAt.add(TokenKind.EOF);
        Context context = new Context();
        Options.instance(context).put("--enable-preview", "true");
        new JavacFileManager(context, true, UTF_8);
        DiagnosticCollector<JavaFileObject> diagnosticCollector = new DiagnosticCollector<>();
        context.put(DiagnosticListener.class, diagnosticCollector);
        Log log = Log.instance(context);
        log.useSource(new SimpleJavaFileObject(URI.create("Source.java"), Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) throws IOException {
                return text;
            }
        });
        DeferredDiagnosticHandler diagnostics = new DeferredDiagnosticHandler(log);
        List<RawTok> rawToks = JavacTokens.getTokens(text, context, stopAt);
        if (getDiagnostics(diagnostics).stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR)) {
            return List.of(new Tok(0, "", "", 0, 0, true, null)); // EOF
        }
        int kN = 0;
        List<Tok> toks = new ArrayList<>();
        var continuedComments = new HashSet<Integer>();
        int charI = 0;
        int columnI = 0;
        for (RawTok t : splitTrailingLineComments(text, lexed.apply(rawToks))) {
            if (stopAt.contains(t.kind())) {
                break;
            }
            int charI0 = t.pos();
            String tokText = text.substring(charI0, t.endPos()); // The token's source text.
            char tokText0 = tokText.charAt(0); // The token's first character.
            final boolean isToken; // Is this tok a token?
            final boolean isNumbered; // Is this tok numbered? (tokens and comments)
            String extraNewline = null; // Extra newline at end?
            List<String> strings = new ArrayList<>();
            if (Character.isWhitespace(tokText0)) {
                int escape = tokText.indexOf('\\');
                if (escape != -1) {
                    throw error(text, charI0 + escape, "Unicode escapes not allowed in whitespace");
                }
                isToken = false;
                isNumbered = false;
                Iterator<String> it = Newlines.lineIterator(tokText);
                while (it.hasNext()) {
                    String line = it.next();
                    String newline = Newlines.getLineEnding(line);
                    if (newline != null) {
                        String spaces = line.substring(0, line.length() - newline.length());
                        if (!spaces.isEmpty()) {
                            strings.add(spaces);
                        }
                        strings.add(newline);
                    } else if (!line.isEmpty()) {
                        strings.add(line);
                    }
                }
            } else if (t.kind() == TokenKind.CHARLITERAL || t.kind() == TokenKind.STRINGLITERAL) {
                checkLiteral(text, charI0, t.kind(), tokText);
                isToken = true;
                isNumbered = true;
                strings.add(tokText);
            } else if (tokText.startsWith("//") || (tokText.startsWith("/*") && tokText.endsWith("*/"))) {
                if (tokText.startsWith("//")) {
                    // Since JDK 23 javac can include the line break between two /// comments in a single comment.
                    var escape = indexOfUnicodeLineTerminatorEscape(tokText);
                    if (escape != -1) {
                        throw unicodeWhitespaceOrDelimiterError(text, charI0 + escape);
                    }
                    // For compatibility with an earlier lexer, the newline after a // comment is its own tok.
                    if (tokText.endsWith("\n") || tokText.endsWith("\r")) {
                        extraNewline = checkNotNull(Newlines.getLineEnding(tokText));
                        tokText = tokText.substring(0, tokText.length() - extraNewline.length());
                    }
                }
                isToken = false;
                isNumbered = true;
                strings.add(tokText);
            } else if (t.kind() == null) {
                // A non-token that is neither whitespace nor a comment, because a Unicode escape in a comment
                // delimiter or line terminator changed how javac lexed it. A block comment is only misidentified if
                // its closing delimiter is escaped.
                int escape = tokText.startsWith("/*") ? tokText.lastIndexOf('\\') : tokText.indexOf('\\');
                throw unicodeWhitespaceOrDelimiterError(text, charI0 + Math.max(escape, 0));
            } else if (tokText.indexOf('\\') != -1) {
                throw error(
                        text,
                        charI0 + tokText.indexOf('\\'),
                        "Unicode escapes not allowed in identifiers, keywords, operators, or numeric literals");
            } else if (indexOfIgnorable(tokText) != -1) {
                // javac discards ignorable characters in identifiers and keywords, e.g. `in`, U+200B, `t` is lexed as
                // the keyword `int`.
                throw error(
                        text,
                        charI0 + indexOfIgnorable(tokText),
                        "Ignorable characters not allowed in identifiers or keywords");
            } else if (Character.isJavaIdentifierStart(tokText0)
                    || Character.isDigit(tokText0)
                    || (tokText0 == '.' && tokText.length() > 1 && Character.isDigit(tokText.charAt(1)))) {
                // Identifier, keyword, or numeric literal (a dot may begin a number, as in .2D).
                isToken = true;
                isNumbered = true;
                strings.add(tokText);
            } else {
                // Other tokens ("+" or "++" or ">>" are broken into one-character toks, because ">>"
                // cannot be lexed without syntactic knowledge.
                isToken = true;
                isNumbered = true;
                for (int i = 0; i < tokText.length(); i++) {
                    char c = tokText.charAt(i);
                    strings.add(String.valueOf(c));
                }
            }
            if (strings.size() == 1) {
                if (tokText.startsWith("//") && continuesTrailingComment(toks, tokText, text)) {
                    // Keep the first line for the next comparison. The newline and indentation belong to the comment.
                    toks.subList(toks.size() - 2, toks.size()).clear();
                    continuedComments.add(toks.size() - 1);
                } else {
                    toks.add(new Tok(isNumbered ? kN++ : -1, tokText, tokText, charI, columnI, isToken, t.kind()));
                }
                charI += tokText.length();
                columnI = updateColumn(columnI, tokText);
            } else {
                for (String str : strings) {
                    toks.add(new Tok(isNumbered ? kN++ : -1, str, str, charI, columnI, isToken, null));
                    charI += str.length();
                    columnI = updateColumn(columnI, str);
                }
            }
            if (extraNewline != null) {
                toks.add(new Tok(-1, extraNewline, extraNewline, charI, columnI, false, null));
                columnI = 0;
                charI += extraNewline.length();
            }
        }
        toks.add(new Tok(kN, "", "", charI, columnI, true, null)); // EOF tok.
        // The next tok (possibly EOF) marks the end of each run. Copy the text once, since appending one line
        // at a time would copy the whole prefix again for every continuation.
        for (int i : continuedComments) {
            var first = toks.get(i);
            var start = first.getPosition();
            var continued = text.substring(start, toks.get(i + 1).getPosition());
            toks.set(i, new Tok(first.getIndex(), continued, continued, start, first.getColumn(), false, first.kind()));
        }
        return List.copyOf(toks);
    }

    /**
     * Rejects literals whose delimiters, or text block line terminators, are Unicode escapes. The formatter operates on
     * the source text of literals, which needs to agree with javac's lexing.
     */
    private static void checkLiteral(String text, int pos, TokenKind kind, String tokText) throws FormatterException {
        int lineTerminator = indexOfUnicodeLineTerminatorEscape(tokText);
        String delimiter;
        String description;
        if (kind == TokenKind.CHARLITERAL) {
            delimiter = "'";
            description = "character literal";
        } else if (Newlines.firstBreak(tokText) != -1 || lineTerminator != -1) {
            // A Unicode line terminator will be rejected below. Here we identify it is in a text block.
            delimiter = "\"\"\"";
            description = "text block";
        } else {
            delimiter = "\"";
            description = "string literal";
        }
        if (!tokText.startsWith(delimiter)) {
            throw error(
                    text, pos + tokText.indexOf('\\'), "Unicode escapes not allowed in " + description + " delimiters");
        }
        if (!tokText.endsWith(delimiter)) {
            throw error(
                    text,
                    pos + tokText.lastIndexOf('\\'),
                    "Unicode escapes not allowed in " + description + " delimiters");
        }
        if (lineTerminator != -1) {
            throw error(
                    text, pos + lineTerminator, "Unicode escapes not allowed in " + description + " line terminators");
        }
    }

    /**
     * Returns the index of the first Unicode escape for a line terminator (LF U+000A or CR U+000D) in {@code s}, or
     * {@code -1}.
     */
    private static int indexOfUnicodeLineTerminatorEscape(String s) {
        var first = s.indexOf('\\');
        if (first == -1) {
            return -1;
        }
        // JLS 3.3 counts backslashes in the translated text, including those produced by escapes. A backslash
        // immediately after a Unicode escape is always eligible to start another escape.
        var oddBackslashes = false;
        var previousWasEscape = false;
        for (var i = first; i < s.length(); i++) {
            if (s.charAt(i) != '\\' || (oddBackslashes && !previousWasEscape)) {
                oddBackslashes = false;
                previousWasEscape = false;
                continue;
            }
            var digits = skipUnicodeMarker(s, i);
            previousWasEscape = digits > i + 1;
            if (!previousWasEscape) {
                oddBackslashes = !oddBackslashes;
                continue;
            }
            if (s.regionMatches(/* ignoreCase= */ true, digits, "000a", 0, 4)
                    || s.regionMatches(/* ignoreCase= */ true, digits, "000d", 0, 4)) {
                return i;
            }
            oddBackslashes = !oddBackslashes && s.regionMatches(/* ignoreCase= */ true, digits, "005c", 0, 4);
            i = digits + 3; // Last of the four hex digits, already validated by javac.
        }
        return -1;
    }

    /** Skips the backslash and any consecutive 'u' characters that introduce a Unicode escape. */
    private static int skipUnicodeMarker(String text, int backslash) {
        var i = backslash + 1;
        while (i < text.length() && text.charAt(i) == 'u') {
            i++;
        }
        return i;
    }

    /** Returns the index of the first identifier-ignorable character in {@code s}, or {@code -1}. */
    private static int indexOfIgnorable(String s) {
        for (int i = 0; i < s.length(); ) {
            int codePoint = s.codePointAt(i);
            if (Character.isIdentifierIgnorable(codePoint)) {
                return i;
            }
            i += Character.charCount(codePoint);
        }
        return -1;
    }

    private static FormatterException unicodeWhitespaceOrDelimiterError(String text, int inputPosition) {
        // In a CRLF with only the LF escaped, earlier JDKs put both characters in whitespace starting at the CR.
        if (inputPosition > 0
                && text.charAt(inputPosition - 1) == '\r'
                && text.regionMatches(/* ignoreCase= */ true, skipUnicodeMarker(text, inputPosition), "000a", 0, 4)) {
            return error(text, inputPosition, "Unicode escapes not allowed in whitespace");
        }
        return error(text, inputPosition, "Unicode escapes not allowed in whitespace or comment delimiters");
    }

    private static FormatterException error(String text, int inputPosition, String message) {
        Position.LineMap lineMap = Position.makeLineMap(text.toCharArray(), text.length(), false);
        return new FormatterException(FormatterDiagnostic.create(
                lineMap.getLineNumber(inputPosition), lineMap.getColumnNumber(inputPosition), message));
    }

    /**
     * Gets diagnostics from a DeferredDiagnosticHandler using reflection.
     * This method handles the API change in JDK 25 where getDiagnostics()
     * changed from returning Queue to List.
     *
     * @param handler the diagnostic handler
     * @return a collection of diagnostics
     */
    private static Collection<JCDiagnostic> getDiagnostics(DeferredDiagnosticHandler handler) {
        try {
            return (Collection<JCDiagnostic>) GET_DIAGNOSTICS.invoke(handler);
        } catch (ReflectiveOperationException e) {
            throw new LinkageError(e.getMessage(), e);
        }
    }

    private static final Method GET_DIAGNOSTICS;

    static {
        try {
            GET_DIAGNOSTICS = DeferredDiagnosticHandler.class.getMethod("getDiagnostics");
        } catch (NoSuchMethodException e) {
            throw new LinkageError(e.getMessage(), e);
        }
    }

    /**
     * Whether {@code comment} continues a trailing line comment in the same column, the way the formatter writes a
     * trailing comment it wraps. Compare each continuation with the first line, even when several lines have joined it.
     *
     * @param toks the toks so far, which end with the trailing comment, a newline and the indentation of
     *     {@code comment} when it continues one
     */
    private static boolean continuesTrailingComment(List<Tok> toks, String comment, String text) {
        var n = toks.size();
        if (n < 3) {
            return false;
        }

        var trailing = toks.get(n - 3);
        var newline = toks.get(n - 2);
        var indentation = toks.get(n - 1);
        if (!trailing.isSlashSlashComment() || !newline.isNewline() || !isSpaces(indentation)) {
            return false;
        }

        // What comes before the trailing comment on its line: code there makes the comment a trailing one, and its
        // length is the comment's column.
        var beforeComment = lineBefore(text, trailing.getPosition());
        return !beforeComment.isBlank()
                && beforeComment.length() == indentation.length()
                && LineComment.prefixLength(trailing.getOriginalText()) == LineComment.prefixLength(comment)
                && !NonNlsMarkers.isMarkersOnly(trailing.getOriginalText())
                && !NonNlsMarkers.isMarkersOnly(comment);
    }

    private static boolean isSpaces(Tok tok) {
        return !tok.isToken() && !tok.isNewline() && !tok.isComment();
    }

    /**
     * From JDK 23 on, javac returns a run of {@code ///} lines as one comment. If non-blank text (including a block
     * comment) precedes the run on its first line, split it into one comment per line with the line break and
     * indentation between them, as on earlier JDKs. This lets {@link #continuesTrailingComment} decide which lines
     * continue the trailing comment. Without the split, the formatter would align every line with the first.
     * A run that starts on a line of its own stays intact. If nothing needs splitting, reuse javac's token list.
     */
    @VisibleForTesting
    static List<RawTok> splitTrailingLineComments(String text, List<RawTok> rawToks) {
        List<RawTok> result = null;
        var unchangedStart = 0;
        for (var i = 0; i < rawToks.size(); i++) {
            var rawTok = rawToks.get(i);
            var start = rawTok.pos();
            var end = rawTok.endPos();
            if (!text.startsWith("//", start)) {
                continue;
            }
            var lines = new Newlines.LineCursor(text, start, end);
            if (!lines.hasNextLine() || lineBefore(text, start).isBlank()) {
                continue;
            }
            if (result == null) {
                result = new ArrayList<>(rawToks.size());
            }
            // Copy the untouched tokens between runs only when we reach a run that needs splitting.
            for (var j = unchangedStart; j < i; j++) {
                result.add(rawToks.get(j));
            }
            unchangedStart = i + 1;
            var commentStart = start;
            while (lines.hasNextLine()) {
                var commentEnd = lines.end();
                lines.advance();
                // javac skips blanks, tabs and form feeds before the next line's slashes.
                var next = lines.start();
                while (next < lines.end() && " \t\f".indexOf(text.charAt(next)) != -1) {
                    next++;
                }
                result.add(new RawTok(null, commentStart, commentEnd));
                result.add(new RawTok(null, commentEnd, next));
                commentStart = next;
            }
            result.add(new RawTok(null, commentStart, end));
        }
        if (result == null) {
            return rawToks;
        }
        for (var j = unchangedStart; j < rawToks.size(); j++) {
            result.add(rawToks.get(j));
        }
        return result;
    }

    /**
     * The text before {@code position} on its line. It looks back only to the line break before it: looking for each
     * kind of line break in turn went back to the start of the file for the kind it does not use.
     */
    private static String lineBefore(String text, int position) {
        var lineStart = position;
        while (lineStart > 0 && !Newlines.isNewline(text.charAt(lineStart - 1))) {
            lineStart--;
        }
        return text.substring(lineStart, position);
    }

    private static int updateColumn(int columnI, String originalTokText) {
        Integer last = Iterators.getLast(Newlines.lineOffsetIterator(originalTokText));
        if (last > 0) {
            columnI = originalTokText.length() - last;
        } else {
            columnI += originalTokText.length();
        }
        return columnI;
    }

    private static List<Token> buildTokens(List<Tok> toks) {
        var tokens = new ArrayList<Token>();
        int k = 0;
        int kN = toks.size();

        // Remaining non-tokens before the token go here.
        var toksBefore = new ArrayList<Tok>();

        OUTERMOST:
        while (k < kN) {
            while (!toks.get(k).isToken()) {
                Tok tok = toks.get(k++);
                toksBefore.add(tok);
                if (isParamComment(tok)) {
                    while (toks.get(k).isNewline()) {
                        // drop newlines after parameter comments
                        k++;
                    }
                }
            }
            Tok tok = toks.get(k++);

            // Non-tokens starting on the same line go here too.
            var toksAfter = new ArrayList<Tok>();
            OUTER:
            while (k < kN && !toks.get(k).isToken()) {
                // Don't attach inline comments to certain leading tokens, e.g. for `f(/*flag1=*/true).
                //
                // Attaching inline comments to the right token is hard, and this barely
                // scratches the surface. But it's enough to do a better job with parameter
                // name comments.
                //
                // TODO(cushon): find a better strategy.
                if (toks.get(k).isSlashStarComment()) {
                    switch (tok.getText()) {
                        case "(", "<", "." -> {
                            break OUTER;
                        }
                        default -> {}
                    }
                }
                // A javadoc comment documents what follows it, also on the line of the code before it: trailing that
                // code, it would get its indentation and blank lines, and the next run those of what follows (#343).
                if (toks.get(k).isJavadocComment()) {
                    break OUTER;
                }
                if (isParamComment(toks.get(k))) {
                    tokens.add(new Token(List.copyOf(toksBefore), tok, List.copyOf(toksAfter)));
                    toksBefore = new ArrayList<>();
                    toksBefore.add(toks.get(k++));
                    // drop newlines after parameter comments
                    while (toks.get(k).isNewline()) {
                        k++;
                    }
                    continue OUTERMOST;
                }
                Tok nonTokenAfter = toks.get(k++);
                toksAfter.add(nonTokenAfter);
                if (Newlines.containsBreaks(nonTokenAfter.getText())) {
                    break;
                }
            }
            tokens.add(new Token(List.copyOf(toksBefore), tok, List.copyOf(toksAfter)));
            toksBefore = new ArrayList<>();
        }
        return List.copyOf(tokens);
    }

    private static boolean isParamComment(Tok tok) {
        return tok.isSlashStarComment() && tok.getText().matches("\\/\\*[A-Za-z0-9\\s_\\-]+=\\s*\\*\\/");
    }

    /**
     * Convert from an offset and length flag pair to a token range.
     *
     * @param offset the {@code 0}-based offset in characters
     * @param length the length in characters
     * @return the {@code 0}-based {@link Range} of tokens
     * @throws FormatterException on formatting errors
     */
    Range<Integer> characterRangeToTokenRange(int offset, int length) throws FormatterException {
        int requiredLength = offset + length;
        if (requiredLength > text.length()) {
            throw new FormatterException(String.format(
                    "error: invalid length %d, offset + length (%d) is outside the file", length, requiredLength));
        }
        if (length < 0) {
            return EMPTY_RANGE;
        }
        if (length == 0) {
            // 0 stands for "format the line under the cursor"
            length = 1;
        }
        Collection<Token> enclosed = getPositionTokenMap()
                .subRangeMap(Range.closedOpen(offset, offset + length))
                .asMapOfRanges()
                .values();
        if (enclosed.isEmpty()) {
            return EMPTY_RANGE;
        }
        return Range.closedOpen(
                enclosed.iterator().next().getTok().getIndex(),
                getLast(enclosed).getTok().getIndex() + 1);
    }

    /**
     * Get the number of toks.
     *
     * @return the number of toks, including the EOF tok
     */
    int getkN() {
        return kN;
    }

    /**
     * Get the Token by index.
     *
     * @param k the token index
     */
    Token getToken(int k) {
        return kToToken[k];
    }

    /**
     * Get the input tokens.
     *
     * @return the input tokens
     */
    @Override
    public List<? extends Input.Token> getTokens() {
        return tokens;
    }

    /**
     * Get the navigable map from position to {@link Token}. Used to look for tokens following a given one, and to
     * implement the --offset and --length flags to reformat a character range in the input file.
     *
     * @return the navigable map from position to {@link Token}
     */
    @Override
    public RangeMap<Integer, Token> getPositionTokenMap() {
        return positionTokenMap;
    }

    @Override
    public String toString() {
        return MoreObjects.toStringHelper(this)
                .add("tokens", tokens)
                .add("super", super.toString())
                .toString();
    }

    @Nullable
    private JCCompilationUnit unit;

    @Override
    public int getLineNumber(int inputPosition) {
        Verify.verifyNotNull(unit, "Expected compilation unit to be set.");
        return unit.getLineMap().getLineNumber(inputPosition);
    }

    @Override
    public int getColumnNumber(int inputPosition) {
        Verify.verifyNotNull(unit, "Expected compilation unit to be set.");
        return unit.getLineMap().getColumnNumber(inputPosition);
    }

    // TODO(cushon): refactor JavaInput so the CompilationUnit can be passed into
    // the constructor.
    public void setCompilationUnit(JCCompilationUnit unit) {
        this.unit = unit;
    }

    public RangeSet<Integer> characterRangesToTokenRanges(Collection<Range<Integer>> characterRanges)
            throws FormatterException {
        RangeSet<Integer> tokenRangeSet = TreeRangeSet.create();
        for (Range<Integer> characterRange0 : characterRanges) {
            Range<Integer> characterRange = characterRange0.canonical(DiscreteDomain.integers());
            tokenRangeSet.add(characterRangeToTokenRange(
                    characterRange.lowerEndpoint(), characterRange.upperEndpoint() - characterRange.lowerEndpoint()));
        }
        return tokenRangeSet;
    }
}
