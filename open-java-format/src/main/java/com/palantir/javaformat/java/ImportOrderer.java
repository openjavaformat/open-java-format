/*
 * Copyright 2016 Google Inc.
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

import static com.google.common.collect.Iterables.getLast;
import static com.google.common.primitives.Booleans.trueFirst;
import static com.palantir.javaformat.java.JavaFormatterOptions.Style;
import static com.palantir.javaformat.java.JavaInput.buildToks;

import com.google.common.base.CharMatcher;
import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.palantir.javaformat.Newlines;
import com.palantir.javaformat.java.JavaInput.Tok;
import com.sun.tools.javac.parser.Tokens.TokenKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Orders imports in Java source code. */
public final class ImportOrderer {

    private static final Splitter DOT_SPLITTER = Splitter.on('.');

    /**
     * Reorder the inputs in {@code text}, a complete Java program. On success, another complete Java program is
     * returned, which is the same as the original except the imports are in order.
     *
     * @throws FormatterException if the input could not be parsed.
     */
    public static String reorderImports(String text, Style style) throws FormatterException {
        List<Tok> toks = buildToks(text, CLASS_START);
        return new ImportOrderer(text, toks, style).reorderImports();
    }

    /**
     * Reorder the inputs in {@code text}, a complete Java program, in Google style. On success, another complete Java
     * program is returned, which is the same as the original except the imports are in order.
     *
     * @deprecated Use {@link #reorderImports(String, Style)} instead
     * @throws FormatterException if the input could not be parsed.
     */
    @Deprecated
    public static String reorderImports(String text) throws FormatterException {
        return reorderImports(text, Style.GOOGLE);
    }

    private String reorderImports() throws FormatterException {
        int firstImportStart;
        Optional<Integer> maybeFirstImport = findIdentifier(0, IMPORT_OR_CLASS_START);
        if (!maybeFirstImport.isPresent() || !tokenAt(maybeFirstImport.get()).equals("import")) {
            // No imports, so nothing to do.
            return text;
        }
        firstImportStart = maybeFirstImport.get();
        int unindentedFirstImportStart = unindent(firstImportStart);

        ImportsAndIndex imports = scanImports(firstImportStart);
        int afterLastImport = imports.index;

        // Another import before the next class (etc) definition means something other than whitespace and comments
        // separates the imports, such as a stray `;`, which javac rejects from Java 21 on. Leave the imports as they
        // are rather than fail the whole file (google/google-java-format#1528): the formatter reports what is wrong
        // with the file, or formats it if nothing is.
        Optional<Integer> maybeLaterImport = findIdentifier(afterLastImport, IMPORT_OR_CLASS_START);
        if (maybeLaterImport.isPresent() && tokenAt(maybeLaterImport.get()).equals("import")) {
            return text;
        }

        StringBuilder result = new StringBuilder();
        String prefix = tokString(0, unindentedFirstImportStart);
        result.append(prefix);
        if (!prefix.isEmpty() && Newlines.getLineEnding(prefix) == null) {
            result.append(lineSeparator).append(lineSeparator);
        }
        result.append(reorderedImportsString(imports.imports));

        List<String> tail = new ArrayList<>();
        tail.add(CharMatcher.whitespace().trimLeadingFrom(textAfterImport(afterLastImport, toks.size())));
        if (!toks.isEmpty()) {
            Tok lastTok = getLast(toks);
            int tailStart = lastTok.getPosition() + lastTok.length();
            tail.add(text.substring(tailStart));
        }
        if (tail.stream().anyMatch(s -> !s.isEmpty())) {
            result.append(lineSeparator);
            tail.forEach(result::append);
        }

        return result.toString();
    }

    /**
     * {@link TokenKind}s that indicate the start of a type definition. We use this to avoid scanning the whole file,
     * since we know that imports must precede any type definition.
     */
    private static final Set<TokenKind> CLASS_START = Set.of(TokenKind.CLASS, TokenKind.INTERFACE, TokenKind.ENUM);

    /**
     * We use this set to find the first import, and again to check that there are no imports after the place we stopped
     * gathering them. An annotation definition ({@code @interface}) is two tokens, the second which is
     * {@code interface}, so we don't need a separate entry for that.
     */
    private static final Set<String> IMPORT_OR_CLASS_START = Set.of("import", "class", "interface", "enum");

    /**
     * A {@link Comparator} that orders {@link Import}s by Google Style, defined at
     * https://google.github.io/styleguide/javaguide.html#s3.3.3-import-ordering-and-spacing.
     *
     * <p>Google Style does not use module imports ({@code import module foo.bar;}, JEP 511); when present, they
     * sort between static and non-static type imports, matching google-java-format.
     */
    private static final Comparator<Import> GOOGLE_IMPORT_COMPARATOR = Comparator.comparing(
                    Import::isStatic, trueFirst())
            .thenComparing(Import::isModule, trueFirst())
            .thenComparing(Import::imported)
            // Imports that compare equal collapse into one, so two that are written differently -- one of them
            // carrying a comment inside it or on the lines before it, say -- must not compare equal, or that comment
            // disappears with it.
            .thenComparing(Import::declaration)
            .thenComparing(Import::leading);

    /**
     * A {@link Comparator} that orders {@link Import}s by AOSP Style, defined at
     * https://source.android.com/setup/contribute/code-style#order-import-statements and implemented in IntelliJ at
     * https://android.googlesource.com/platform/development/+/master/ide/intellij/codestyles/AndroidStyle.xml.
     *
     * <p>As with {@link #GOOGLE_IMPORT_COMPARATOR}, module imports sort after static imports.
     */
    private static final Comparator<Import> AOSP_IMPORT_COMPARATOR = Comparator.comparing(Import::isStatic, trueFirst())
            .thenComparing(Import::isModule, trueFirst())
            .thenComparing(Import::isAndroid, trueFirst())
            .thenComparing(Import::isThirdParty, trueFirst())
            .thenComparing(Import::isJava, trueFirst())
            .thenComparing(Import::imported)
            .thenComparing(Import::declaration)
            .thenComparing(Import::leading);

    /**
     * Determines whether to insert a blank line between the {@code prev} and {@code curr} {@link Import}s based on
     * Google style.
     */
    private static boolean shouldInsertBlankLineGoogle(Import prev, Import curr) {
        return prev.isStatic() != curr.isStatic() || prev.isModule() != curr.isModule();
    }

    /**
     * Determines whether to insert a blank line between the {@code prev} and {@code curr} {@link Import}s based on AOSP
     * style.
     */
    private static boolean shouldInsertBlankLineAosp(Import prev, Import curr) {
        if (prev.isStatic() != curr.isStatic() || prev.isModule() != curr.isModule()) {
            return true;
        }
        // insert blank line between "com.android" from "com.anythingelse"
        if (prev.isAndroid() && !curr.isAndroid()) {
            return true;
        }
        return !prev.topLevel().equals(curr.topLevel());
    }

    private final String text;
    private final List<Tok> toks;
    private final String lineSeparator;
    private final Comparator<Import> importComparator;
    private final BiFunction<Import, Import, Boolean> shouldInsertBlankLineFn;

    @SuppressWarnings("deprecation")
    private ImportOrderer(String text, List<Tok> toks, Style style) {
        this.text = text;
        this.toks = toks;
        this.lineSeparator = Newlines.guessLineSeparator(text);
        if (style.equals(Style.GOOGLE) || style.equals(Style.OJF) || style.equals(Style.PALANTIR)) {
            this.importComparator = GOOGLE_IMPORT_COMPARATOR;
            this.shouldInsertBlankLineFn = ImportOrderer::shouldInsertBlankLineGoogle;
        } else if (style.equals(Style.AOSP)) {
            this.importComparator = AOSP_IMPORT_COMPARATOR;
            this.shouldInsertBlankLineFn = ImportOrderer::shouldInsertBlankLineAosp;
        } else {
            throw new IllegalArgumentException("Unsupported code style: " + style);
        }
    }

    /** An import statement. */
    class Import {
        private final String imported;
        private final boolean isStatic;
        private final boolean isModule;
        private final String leading;
        private final String trailing;
        private final String lineComment;
        private final String declaration;

        Import(
                String imported,
                String leading,
                String trailing,
                String lineComment,
                boolean isStatic,
                boolean isModule,
                String declaration) {
            this.imported = imported;
            this.leading = leading;
            this.trailing = trailing;
            this.lineComment = lineComment;
            this.isStatic = isStatic;
            this.isModule = isModule;
            this.declaration = declaration;
        }

        /**
         * The declaration as it will be written: the {@code import} keyword through the semicolon, with whitespace
         * normalized and any comments left in the slot the author wrote them in.
         */
        String declaration() {
            return declaration;
        }

        /** The name being imported, for example {@code java.util.List}. */
        String imported() {
            return imported;
        }

        /** True if this is {@code import static}. */
        boolean isStatic() {
            return isStatic;
        }

        /** True if this is {@code import module} (JEP 511). */
        boolean isModule() {
            return isModule;
        }

        /** The top-level package of the import. */
        String topLevel() {
            return DOT_SPLITTER.split(imported()).iterator().next();
        }

        /** True if this is an Android import per AOSP style. */
        boolean isAndroid() {
            return Stream.of("android.", "androidx.", "dalvik.", "libcore.", "com.android.")
                    .anyMatch(imported::startsWith);
        }

        /** True if this is a Java import per AOSP style. */
        boolean isJava() {
            return switch (topLevel()) {
                case "java", "javax" -> true;
                default -> false;
            };
        }

        /**
         * The comments that stood between the previous import and this one, including the line terminator after the
         * last of them, or empty. They move with this import.
         */
        String leading() {
            return leading;
        }

        /** The block comments after the final {@code ;} on the import's own line, and the spaces around them. */
        String trailing() {
            return trailing;
        }

        /** The {@code //} comment at the end of the import's own line, with the lines that continue it, or empty. */
        String lineComment() {
            return lineComment;
        }

        /** True if this is a third-party import per AOSP style. */
        public boolean isThirdParty() {
            return !(isAndroid() || isJava());
        }

        /**
         * Appends one or multiple lines: the comments before the import, the import itself and following comments,
         * including the line terminator.
         */
        void appendTo(StringBuilder sb) {
            sb.append(leading());
            sb.append(declaration());
            if (lineComment().isEmpty()) {
                sb.append(CharMatcher.whitespace().trimTrailingFrom(trailing()));
            } else {
                sb.append(trailing());
                appendLineComment(sb, lineComment());
            }
            sb.append(lineSeparator);
        }
    }

    /**
     * Renders one import declaration from the toks it is made of. Whitespace between the toks is normalized, since the
     * style guide puts one import on a line of its own, but a comment stays in the slot the author wrote it in rather
     * than being moved to wherever the rendered declaration can accommodate it.
     */
    private final class Declaration {
        private final StringBuilder text = new StringBuilder();
        private boolean atLineStart = false;

        /** Appends one tok: a keyword, an identifier, {@code .}, {@code *}, {@code ;}, or a comment. */
        void append(String piece) {
            if (text.length() > 0 && !atLineStart && needsSpaceBefore(piece)) {
                text.append(' ');
            }
            text.append(piece);
            atLineStart = false;
            if (piece.startsWith("//")) {
                // A // comment swallows the rest of its line, so the declaration continues on the next one.
                text.append(lineSeparator);
                atLineStart = true;
            }
        }

        private boolean needsSpaceBefore(String piece) {
            if (piece.equals(".") || piece.equals(";") || piece.equals("*")) {
                return false;
            }
            return text.charAt(text.length() - 1) != '.';
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    private String tokString(int start, int end) {
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < end; i++) {
            sb.append(toks.get(i).getOriginalText());
        }
        return sb.toString();
    }

    /**
     * The toks from {@code start}, where an import ends, to {@code end}. A Markdown doc comment on the line of the
     * import goes to a line of its own, and the lines that continue it start their lines too.
     */
    private String textAfterImport(int start, int end) {
        if (!isMarkdownDocCommentToken(start) || isNewlineToken(start - 1)) {
            return tokString(start, end);
        }

        var sb = new StringBuilder();
        appendLineComment(sb, tokenAt(start));
        return sb.append(tokString(start + 1, end)).toString();
    }

    /** The indentation of the lines that continue a line comment. */
    private static final Pattern CONTINUATION_INDENTATION = Pattern.compile("(?<=[\\r\\n])[ \\t\\f]+");

    /**
     * Appends a line comment, and puts the lines that continue it in the column it starts in now. In another one,
     * {@link JavaInput} would take them for a comment of their own, about what is below them.
     */
    private static void appendLineComment(StringBuilder sb, String comment) {
        var lineStart = sb.length();
        while (lineStart > 0 && !Newlines.isNewline(sb.charAt(lineStart - 1))) {
            lineStart--;
        }
        var indentation = " ".repeat(sb.length() - lineStart);
        sb.append(CONTINUATION_INDENTATION.matcher(comment).replaceAll(indentation));
    }

    private static class ImportsAndIndex {
        final SortedSet<Import> imports;
        final int index;

        ImportsAndIndex(SortedSet<Import> imports, int index) {
            this.imports = imports;
            this.index = index;
        }
    }

    /**
     * Scans a sequence of import lines. The parsing uses this approximate grammar:
     *
     * <pre>{@code
     * <imports> -> (<end-of-line> | <import>)*
     * <import> -> <comments-and-line-breaks>? "import" <ignorable> (("static" | "module") <ignorable>)?
     *    <identifier> ("." <identifier>)* ("." "*")? <ignorable>? ";"
     *    (<whitespace> | <block-comment>)* <line-comment>? <end-of-line>?
     * <ignorable> -> (<whitespace> | <end-of-line> | <comment>)+
     * }</pre>
     *
     * The {@code <line-comment>} after the {@code ;} is a {@code //} comment that is not a Markdown doc comment
     * ({@code ///}).
     *
     * The comments before an import are the ones between it and the previous import, so the first import has none: the
     * text before it is left where it is. The comments on the lines after the last import, as a Markdown doc comment on
     * its line, belong to whatever follows it.
     *
     * @param i the index to start parsing at.
     * @return the result of parsing the imports.
     * @throws FormatterException if imports could not parsed according to the grammar.
     */
    private ImportsAndIndex scanImports(int i) throws FormatterException {
        int afterLastImport = i;
        var imports = new TreeSet<Import>(importComparator);
        String leading = "";
        // JavaInput.buildToks appends a zero-width EOF token after all tokens. It won't match any
        // of our tests here and protects us from running off the end of the toks list. Since it is
        // zero-width it doesn't matter if we include it in our string concatenation at the end.
        while (i < toks.size() && tokenAt(i).equals("import")) {
            Declaration declaration = new Declaration();
            declaration.append(tokenAt(i));
            i++;
            i = skipIgnored(i, declaration);
            boolean isModule = isModuleKeyword(i);
            if (isModule) {
                declaration.append(tokenAt(i));
                i++;
                i = skipIgnored(i, declaration);
            }
            boolean isStatic = !isModule && tokenAt(i).equals("static");
            if (isStatic) {
                declaration.append(tokenAt(i));
                i++;
                i = skipIgnored(i, declaration);
            }
            if (!isIdentifierToken(i)) {
                throw new FormatterException("Unexpected token after import: " + tokenAt(i));
            }
            StringAndIndex imported = scanImported(i, declaration);
            String importedName = imported.string;
            i = imported.index;
            i = skipIgnored(i, declaration);
            if (!tokenAt(i).equals(";")) {
                throw new FormatterException("Expected ; after import");
            }
            declaration.append(";");
            while (tokenAt(i).equals(";")) {
                // Extra semicolons are not allowed by the JLS but are accepted by javac.
                i++;
            }
            StringBuilder trailing = new StringBuilder();
            // The comments on the same line as the `;` trail this import and stay with it: block comments, and a line
            // comment at the end of the line. A comment on a later line goes with what is below it, so only same-line
            // toks are absorbed here. Javadoc is excluded: the formatter moves a javadoc comment onto a line of its
            // own, so it is taken as one of the comments below the import from the start. So is a Markdown doc comment.
            while (isSpaceToken(i) || isBlockCommentToken(i)) {
                trailing.append(tokenAt(i));
                i++;
            }
            var lineComment = "";
            if (isSlashSlashCommentToken(i) && !isMarkdownDocCommentToken(i)) {
                lineComment = tokenAt(i);
                i++;
            }
            if (isNewlineToken(i)) {
                i++;
            }
            imports.add(new Import(
                    importedName,
                    leading,
                    trailing.toString(),
                    lineComment,
                    isStatic,
                    isModule,
                    declaration.toString()));
            // Remember the position just after the import we just saw, before skipping blank lines.
            // If the next thing after the blank lines is not another import then we don't want to
            // include those blank lines in the text to be replaced.
            afterLastImport = i;
            while (isNewlineToken(i) || isSpaceToken(i)) {
                i++;
            }
            // Comments between this import and the next one go with the next one, so they move with it when the
            // imports are sorted. Comments after the last import belong to whatever follows it.
            leading = "";
            int next = i;
            while (isCommentToken(next) || isNewlineToken(next) || isSpaceToken(next)) {
                next++;
            }
            if (next > i && tokenAt(next).equals("import")) {
                leading = CharMatcher.whitespace().trimFrom(textAfterImport(afterLastImport, next)) + lineSeparator;
                i = next;
            }
        }
        return new ImportsAndIndex(Collections.unmodifiableSortedSet(imports), afterLastImport);
    }

    // Produces the sorted output based on the imports we have scanned.
    private String reorderedImportsString(SortedSet<Import> imports) {
        Preconditions.checkArgument(!imports.isEmpty(), "imports");

        // Pretend that the first import was preceded by another import of the same kind, so we don't
        // insert a newline there.
        Import prevImport = imports.iterator().next();

        StringBuilder sb = new StringBuilder();
        for (Import currImport : imports) {
            if (shouldInsertBlankLineFn.apply(prevImport, currImport)) {
                // Blank line between static and non-static imports.
                sb.append(lineSeparator);
            }
            currImport.appendTo(sb);
            prevImport = currImport;
        }
        return sb.toString();
    }

    private static class StringAndIndex {
        private final String string;
        private final int index;

        StringAndIndex(String string, int index) {
            this.string = string;
            this.index = index;
        }
    }

    /**
     * Scans the imported thing, the dot-separated name that comes after import [static] and before the semicolon.
     * Whitespace, line terminators and comments may appear between its parts, as they may anywhere else in the
     * declaration; the returned name contains none of them. Wildcard imports are supported: if the input is
     * {@code import java.util.*;} then the returned string will be {@code java.util.*}.
     *
     * @param start the index of the start of the identifier. If the import is {@code import java.util.List;} then this
     *     index points to the token {@code java}.
     * @param declaration collects the toks scanned, so a comment between the parts of the name keeps its place
     * @return the parsed import ({@code java.util.List} in the example) and the index of the first token after the
     *     imported thing ({@code ;} in the example).
     * @throws FormatterException if the imported name could not be parsed.
     */
    private StringAndIndex scanImported(int start, Declaration declaration) throws FormatterException {
        int i = start;
        StringBuilder imported = new StringBuilder();
        // At the start of each iteration of this loop, i points to an identifier.
        // On exit from the loop, i points to a token after an identifier or after *.
        while (true) {
            Preconditions.checkState(isIdentifierToken(i));
            imported.append(tokenAt(i));
            declaration.append(tokenAt(i));
            i++;
            i = skipIgnored(i, declaration);
            if (!tokenAt(i).equals(".")) {
                return new StringAndIndex(imported.toString(), i);
            }
            imported.append('.');
            declaration.append(".");
            i++;
            i = skipIgnored(i, declaration);
            if (tokenAt(i).equals("*")) {
                imported.append('*');
                declaration.append("*");
                return new StringAndIndex(imported.toString(), i + 1);
            } else if (!isIdentifierToken(i)) {
                throw new FormatterException("Could not parse imported name, at: " + tokenAt(i));
            }
        }
    }

    /**
     * Returns the index of the first place where one of the given identifiers occurs, or {@code Optional.empty()} if
     * there is none.
     *
     * @param start the index to start looking at
     * @param identifiers the identifiers to look for
     */
    private Optional<Integer> findIdentifier(int start, Set<String> identifiers) {
        for (int i = start; i < toks.size(); i++) {
            if (isIdentifierToken(i)) {
                String id = tokenAt(i);
                if (identifiers.contains(id)) {
                    return Optional.of(i);
                }
            }
        }
        return Optional.empty();
    }

    /** Returns the given token, or the preceding token if it is a whitespace token. */
    private int unindent(int i) {
        if (i > 0 && isSpaceToken(i - 1)) {
            return i - 1;
        } else {
            return i;
        }
    }

    private String tokenAt(int i) {
        return toks.get(i).getOriginalText();
    }

    /**
     * Returns true if the token at {@code i} is the {@code module} contextual keyword introducing a module import
     * declaration ({@code import module foo.bar;}, JEP 511), as opposed to an ordinary import whose first segment
     * happens to be an identifier literally named {@code module} (for example {@code import module.Foo;}). As with
     * other contextual keywords ({@code var}, {@code yield}, ...), this is disambiguated by lookahead: {@code
     * module} only introduces a module import when the next token is another identifier, rather than {@code .} or
     * {@code ;}. Whitespace, line terminators and comments are skipped, as they are by the parsing that follows.
     */
    private boolean isModuleKeyword(int i) {
        if (!tokenAt(i).equals("module")) {
            return false;
        }
        return isIdentifierToken(skipIgnored(i + 1, new Declaration()));
    }

    /**
     * Skips whitespace, line terminators and comments starting at {@code i}, appending each comment to
     * {@code declaration}, and returns the index of the first token that is none of those. Javadoc comments are not
     * skipped: the formatter moves them onto a line of their own, which would separate the imports, so an import
     * carrying one is rejected, as it was before module imports were supported.
     */
    private int skipIgnored(int i, Declaration declaration) {
        while (i < toks.size()) {
            if (isSpaceToken(i) || isNewlineToken(i)) {
                i++;
            } else if (isSlashSlashCommentToken(i) || isBlockCommentToken(i)) {
                declaration.append(tokenAt(i).trim());
                i++;
            } else {
                break;
            }
        }
        return i;
    }

    private boolean isIdentifierToken(int i) {
        String s = tokenAt(i);
        return !s.isEmpty() && Character.isJavaIdentifierStart(s.codePointAt(0));
    }

    private boolean isSpaceToken(int i) {
        String s = tokenAt(i);
        if (s.isEmpty()) {
            return false;
        } else {
            return " \t\f".indexOf(s.codePointAt(0)) >= 0;
        }
    }

    private boolean isSlashSlashCommentToken(int i) {
        return toks.get(i).isSlashSlashComment();
    }

    /**
     * True if the tok is a Markdown doc comment, {@code ///}. From JDK 23 on javac reads it and the {@code ///} lines
     * under it as one comment, the doc comment of the declaration below; before, each line is a {@code //} comment of
     * its own. Taking the first line with what is below, as the others are, sorts the imports the same on every JDK.
     */
    private boolean isMarkdownDocCommentToken(int i) {
        return tokenAt(i).startsWith("///");
    }

    /** True if the tok is a {@code /* *}{@code /} comment that is not javadoc. */
    private boolean isBlockCommentToken(int i) {
        return toks.get(i).isSlashStarComment() && !toks.get(i).isJavadocComment();
    }

    /** True if the tok is a comment of any kind, javadoc included. */
    private boolean isCommentToken(int i) {
        return toks.get(i).isComment();
    }

    /** True if {@code text} ends in a line terminator. */
    private static boolean endsInNewline(CharSequence text) {
        return text.length() > 0
                && Newlines.isNewline(
                        text.subSequence(text.length() - 1, text.length()).toString());
    }

    private boolean isNewlineToken(int i) {
        return toks.get(i).isNewline();
    }
}
