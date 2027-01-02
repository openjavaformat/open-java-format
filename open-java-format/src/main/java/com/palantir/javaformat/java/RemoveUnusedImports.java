/*
 * Copyright 2016 Google Inc. All Rights Reserved.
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

package com.palantir.javaformat.java;

import com.google.common.base.CharMatcher;
import com.google.common.collect.Range;
import com.google.common.collect.RangeMap;
import com.google.common.collect.RangeSet;
import com.google.common.collect.TreeRangeMap;
import com.google.common.collect.TreeRangeSet;
import com.palantir.javaformat.Newlines;
import com.sun.source.doctree.ReferenceTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.DocTreeScanner;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.api.JavacTrees;
import com.sun.tools.javac.tree.DCTree.DCReference;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.tree.JCTree.JCFieldAccess;
import com.sun.tools.javac.tree.JCTree.JCIdent;
import com.sun.tools.javac.util.Context;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Removes unused imports from a source file. An import that only Javadoc uses, in a reference such as {@code @link},
 * {@code @see} or {@code @throws}, stays.
 */
public class RemoveUnusedImports {

    // Visits an AST, taking out of the candidates every simple name that appears as an identifier, and stops once no
    // candidate is left.
    //
    // No attempt is made to determine whether simple names occur in contexts
    // where they are type names, so there will be false positives. For example,
    // `List` is not identified as unused import below:
    //
    // ```
    // import java.util.List;
    // class List {}
    // ```
    //
    // This is still reasonably effective in practice because type names differ
    // from other kinds of names in casing convention, and simple name
    // clashes between imported and declared types are rare.
    private static final class UsedNameScanner extends TreeScanner<Void, Void> {

        private final Set<String> remaining;

        private UsedNameScanner(Set<String> remaining) {
            this.remaining = remaining;
        }

        /** Skip the imports themselves when checking for usage. */
        @Override
        public Void visitImport(ImportTree importTree, Void unused) {
            return null;
        }

        @Override
        public Void visitIdentifier(IdentifierTree tree, Void unused) {
            remaining.remove(tree.getName().toString());
            return null;
        }

        // The TreeScanner of JDK 17 visits CaseTree#getExpressions, which leave out a pattern label and so the type
        // it names; from JDK 21 it visits CaseTree#getLabels, and the labels are scanned twice, which changes nothing.
        // TODO: remove this override once no release line runs on a JDK older than 21.
        @Override
        public Void visitCase(CaseTree tree, Void unused) {
            scan(tree.getLabels(), null);
            return super.visitCase(tree, null);
        }

        @Override
        public Void scan(@Nullable Tree tree, Void unused) {
            if (tree == null || remaining.isEmpty()) {
                return null;
            }
            return super.scan(tree, null);
        }
    }

    /**
     * Visits an AST, taking out of the candidates every simple name that a Javadoc reference uses ({@code @link},
     * {@code @see}, {@code @throws}, etc.), and stops once no candidate is left.
     */
    private static final class JavadocUsageScanner extends TreePathScanner<Void, Void> {

        private final JavacTrees trees;
        private final Set<String> remaining;
        private final DocTreeSymbolScanner docTreeSymbolScanner = new DocTreeSymbolScanner();
        private final ReferenceScanner referenceScanner = new ReferenceScanner();

        private JavadocUsageScanner(JavacTrees trees, Set<String> remaining) {
            this.trees = trees;
            this.remaining = remaining;
        }

        @Override
        public Void visitImport(ImportTree importTree, Void unused) {
            return null;
        }

        @Override
        public Void scan(@Nullable Tree tree, Void unused) {
            if (tree == null || remaining.isEmpty()) {
                return null;
            }
            // Only super.scan puts the tree on the current path, so here the path ends at its parent; for the
            // compilation unit it is null, which TreePath takes for the root.
            var commentTree = trees.getDocCommentTree(new TreePath(getCurrentPath(), tree));
            if (commentTree != null) {
                docTreeSymbolScanner.scan(commentTree, null);
            }
            return super.scan(tree, null);
        }

        // scan javadoc comments, checking for references to imported types
        private final class DocTreeSymbolScanner extends DocTreeScanner<Void, Void> {
            @Override
            public Void visitReference(ReferenceTree referenceTree, Void unused) {
                var reference = (DCReference) referenceTree;
                if (reference.qualifierExpression != null) {
                    referenceScanner.scan(reference.qualifierExpression, null);
                }
                // Record uses inside method parameters. The javadoc tool doesn't use these, but
                // IntelliJ does.
                if (reference.paramTypes != null) {
                    for (var param : reference.paramTypes) {
                        referenceScanner.scan(param, null);
                    }
                }
                return null;
            }
        }

        // scans the qualifier and parameters of a javadoc reference for possible type names
        private final class ReferenceScanner extends TreeScanner<Void, Void> {
            @Override
            public Void visitIdentifier(IdentifierTree node, Void unused) {
                remaining.remove(node.getName().toString());
                return super.visitIdentifier(node, null);
            }
        }
    }

    public static String removeUnusedImports(final String contents) throws FormatterException {
        return removeUnusedImportsKeepingTree(contents).text();
    }

    /**
     * Removes unused imports as {@link #removeUnusedImports} does, and keeps the tree it parsed. When nothing is
     * removed, the tree is still the tree of the text, and formatting reuses it.
     */
    static Formatter.ParsedSource removeUnusedImportsKeepingTree(String contents) throws FormatterException {
        var context = new Context();
        var unit = Formatter.parse(context, contents);
        var unusedNames = unusedSimpleNames(context, unit, contents);
        var result = applyReplacements(contents, buildReplacements(contents, unit, unusedNames));
        return new Formatter.ParsedSource(result, result.equals(contents) ? unit : null);
    }

    /**
     * The simple names of the imports that go {@link Removal#IF_UNUSED if unused} and that neither the code nor a
     * Javadoc reference uses. The Javadoc is scanned only for the names the code leaves, so a file whose imports the
     * code all uses parses none of it.
     */
    private static Set<String> unusedSimpleNames(Context context, JCCompilationUnit unit, String contents)
            throws FormatterException {
        var remaining = new HashSet<String>();
        // Not var: it would give JCImport, the element type of JDK 21, and from JDK 23 on getImports() also returns
        // JCModuleImport, which is not one (see buildReplacements).
        for (JCTree importDecl : unit.getImports()) {
            var importTree = (ImportTree) importDecl;
            if (removal(unit, importTree) == Removal.IF_UNUSED) {
                remaining.add(getSimpleName(importTree));
            }
        }
        if (!remaining.isEmpty()) {
            new UsedNameScanner(remaining).scan(unit, null);
        }
        if (!remaining.isEmpty()) {
            new JavadocUsageScanner(JavacTrees.instance(context), remaining).scan(unit, null);
        }
        // javac reads a `///` comment as a doc comment only from JDK 23 on, so its links are read here on every JDK. A
        // text
        // without one is not tokenized again.
        if (!remaining.isEmpty() && contents.contains(MarkdownLineBreaks.PREFIX)) {
            MarkdownDocReferences.removeReferencedNames(contents, JavaInput.buildToks(contents, Set.of()), remaining);
        }
        return remaining;
    }

    /** Construct replacements to fix unused imports. */
    private static RangeMap<Integer, String> buildReplacements(
            String contents, JCCompilationUnit unit, Set<String> unusedNames) throws FormatterException {
        RangeMap<Integer, String> replacements = TreeRangeMap.create();
        String sep = Newlines.guessLineSeparator(contents);
        // From JDK 23 on, getImports() also returns JCModuleImport, which is not a JCImport, so iterate
        // over their common supertype and use ImportTree, which both implement.
        for (JCTree importDecl : unit.getImports()) {
            ImportTree importTree = (ImportTree) importDecl;
            if (!isUnused(unit, importTree, unusedNames)) {
                continue;
            }
            // delete the import, and the comments on the rest of its line, which are about it
            var importEnd = Trees.getEndPosition(importDecl, unit);
            int endPosition = endOfTrailingComments(contents, importEnd);
            rejectEscapedCommentEnd(contents, importEnd, endPosition);
            if (endPosition + sep.length() < contents.length()
                    && contents.subSequence(endPosition, endPosition + sep.length())
                            .toString()
                            .equals(sep)) {
                endPosition += sep.length();
            }
            // putCoalescing merges adjacent unused imports into one range, so the blank-line cleanup below sees the
            // whole deleted import block (TreeRangeMap.put does not coalesce).
            replacements.putCoalescing(Range.closedOpen(importDecl.getStartPosition(), endPosition), "");
        }
        // Removing a whole import block can leave the blank line that preceded it stacked on the blank line that
        // followed it (package, blank, imports, blank, type). Collapse one of them, so a single formatting pass leaves
        // one blank line, as the second one did.
        replacements = collapseBlankLinesAroundDeletedImports(contents, replacements, sep);
        if (!replacements.asMapOfRanges().isEmpty()) {
            for (JCTree importDecl : unit.getImports()) {
                var comment = endOfBlockComments(contents, Trees.getEndPosition(importDecl, unit));
                if (contents.startsWith("//", comment) && replacements.get(comment) == null) {
                    moveContinuationLines(contents, comment, replacements);
                }
            }
        }
        return replacements;
    }

    /**
     * Keeps the lines that continue the line comment at {@code start} in its column, which changes when an import
     * before it on its line goes, or one that takes a line break along.
     */
    private static void moveContinuationLines(String contents, int start, RangeMap<Integer, String> replacements)
            throws FormatterException {
        var end = JavaInput.endOfLineComment(contents, start);
        var lines = new Newlines.LineCursor(contents, start, end);
        if (!lines.hasNextLine()) {
            return;
        }

        var column = JavaInput.lineBefore(contents, start).length();
        var newColumn = columnAfter(replacements, contents, start);
        if (newColumn == column) {
            return;
        }

        rejectEscapedCommentEnd(contents, start, end);
        while (lines.hasNextLine()) {
            lines.advance();
            replacements.put(Range.closedOpen(lines.start(), lines.start() + column), " ".repeat(newColumn));
        }
    }

    /** The column of {@code position} once the ranges of {@code deleted} before it are gone. */
    private static int columnAfter(RangeMap<Integer, String> deleted, String contents, int position) {
        var column = 0;
        var before = position - 1;
        while (before >= 0) {
            var range = deleted.getEntry(before);
            if (range != null) {
                before = range.getKey().lowerEndpoint() - 1;
            } else if (Newlines.isNewline(contents.charAt(before))) {
                break;
            } else {
                column++;
                before--;
            }
        }
        return column;
    }

    private static final CharMatcher SPACES = CharMatcher.anyOf(" \t\f");

    /**
     * Returns where the comments that trail an import on its own line end, given the end of the import: the block
     * comments there, and a {@code //} comment at the end of the line, which {@link ImportOrderer} keeps with the import
     * too, with the lines below that continue it in its column, as the formatter wraps a long one. Javadoc and a
     * Markdown doc comment ({@code ///}) document what is below, so they end the trailing comments. The spaces before
     * the next thing on the line are skipped, so the result is where that thing or the line terminator starts.
     */
    private static int endOfTrailingComments(String contents, int pos) {
        var end = endOfBlockComments(contents, pos);
        return contents.startsWith("//", end) && !contents.startsWith("///", end)
                ? JavaInput.endOfLineComment(contents, end)
                : end;
    }

    /** Returns where the spaces and the block comments at {@code pos} end: at the next other thing, such as Javadoc. */
    private static int endOfBlockComments(String contents, int pos) {
        while (true) {
            pos = SPACES.negate().indexIn(contents, pos);
            if (pos < 0) {
                return contents.length();
            }
            if (!contents.startsWith("/*", pos)) {
                return pos;
            }
            int close = contents.indexOf("*/", pos + 2);
            if (close < 0 || isJavadoc(contents.substring(pos, close + 2))) {
                return pos;
            }
            pos = close + 2;
        }
    }

    /**
     * Rejects {@code contents}, as formatting it does, if a Unicode escape ends a comment between {@code start} and
     * {@code end} before its line or its {@code *}{@code /} does: javac reads the escape first, so what follows it is
     * code. Only a file with an escape there is lexed for this. All of it is, since a part may end inside a token.
     */
    private static void rejectEscapedCommentEnd(String contents, int start, int end) throws FormatterException {
        if (contents.substring(start, end).contains("\\u")) {
            JavaInput.buildToks(contents, Set.of());
        }
    }

    /** True if the {@code /* *}{@code /} comment is javadoc, as {@link JavaInput} takes it. */
    private static boolean isJavadoc(String comment) {
        return comment.startsWith("/**") && comment.charAt("/**".length()) != '*' && comment.length() > 4;
    }

    /**
     * Extends contiguous deleted-import ranges so that a blank line that both preceded and followed the imports is not
     * left doubled after the deletion.
     */
    private static RangeMap<Integer, String> collapseBlankLinesAroundDeletedImports(
            String contents, RangeMap<Integer, String> replacements, String sep) {
        if (replacements.asMapOfRanges().isEmpty()) {
            return replacements;
        }
        RangeMap<Integer, String> adjusted = TreeRangeMap.create();
        for (Range<Integer> range : replacements.asMapOfRanges().keySet()) {
            int start = range.lowerEndpoint();
            int end = range.upperEndpoint();
            // Eat one trailing blank line when the deletion sits between blank lines, or at the start of the file,
            // where a leading blank line would otherwise remain after the last import is removed.
            if (isBlankLineAfter(contents, end, sep) && (start == 0 || isBlankLineBefore(contents, start, sep))) {
                end += sep.length();
            }
            adjusted.putCoalescing(Range.closedOpen(start, end), "");
        }
        return adjusted;
    }

    /** True if {@code pos} is immediately preceded by an empty line. */
    private static boolean isBlankLineBefore(String contents, int pos, String sep) {
        if (pos < sep.length() || !contents.regionMatches(pos - sep.length(), sep, 0, sep.length())) {
            return false;
        }
        int endOfPreviousLine = pos - sep.length();
        if (endOfPreviousLine == 0) {
            // The file begins with a blank line before the deleted import.
            return true;
        }
        return endOfPreviousLine >= sep.length()
                && contents.regionMatches(endOfPreviousLine - sep.length(), sep, 0, sep.length());
    }

    /** True if {@code pos} is immediately followed by an empty line (a line break). */
    private static boolean isBlankLineAfter(String contents, int pos, String sep) {
        return pos + sep.length() <= contents.length() && contents.regionMatches(pos, sep, 0, sep.length());
    }

    // ImportTree#isModule() (JEP 511) exists from JDK 23 on; this module compiles with a JDK 21
    // compiler, so it can't be referenced directly.
    @Nullable
    private static final Method IMPORT_TREE_IS_MODULE =
            JavaInputAstVisitor.maybeGetMethod(ImportTree.class, "isModule");

    private static boolean isModuleImport(ImportTree importTree) {
        return IMPORT_TREE_IS_MODULE != null
                && Boolean.TRUE.equals(JavaInputAstVisitor.invoke(IMPORT_TREE_IS_MODULE, importTree));
    }

    private static String getSimpleName(ImportTree importTree) {
        return importTree.getQualifiedIdentifier() instanceof JCIdent
                ? ((JCIdent) importTree.getQualifiedIdentifier()).getName().toString()
                : ((JCFieldAccess) importTree.getQualifiedIdentifier())
                        .getIdentifier()
                        .toString();
    }

    /** When an import goes, decided before the code is scanned. */
    private enum Removal {
        /** The import stays, whatever the code uses. */
        NEVER,
        /** The import goes, whatever the code uses. */
        ALWAYS,
        /** The import goes if neither the code nor a Javadoc reference uses its simple name. */
        IF_UNUSED
    }

    private static boolean isUnused(JCCompilationUnit unit, ImportTree importTree, Set<String> unusedNames) {
        return switch (removal(unit, importTree)) {
            case NEVER -> false;
            case ALWAYS -> true;
            case IF_UNUSED -> unusedNames.contains(getSimpleName(importTree));
        };
    }

    private static Removal removal(JCCompilationUnit unit, ImportTree importTree) {
        if (isModuleImport(importTree)) {
            // A module import binds every exported package of the module, so this scanner can't tell
            // whether it's needed - same as the `.*` wildcard imports below. Never remove it.
            return Removal.NEVER;
        }
        String qualifier = ((JCFieldAccess) importTree.getQualifiedIdentifier())
                .getExpression()
                .toString();
        boolean onDemand = isOnDemand(importTree);
        if (qualifier.equals("java.lang")) {
            // `import java.lang.*;` is always redundant, because java.lang is implicitly imported on demand.
            //
            // A single-type-import such as `import java.lang.Byte;` is *not* always redundant: JLS 6.4.1 says it
            // shadows both types named `Byte` declared elsewhere in the current package and types named `Byte`
            // brought in by an import-on-demand. Dropping it can therefore change which type a simple name resolves
            // to, or make the reference ambiguous and fail to compile. We only ever see a single compilation unit
            // here, so we cannot prove that no such clash exists; keep the import whenever its name is referenced.
            return onDemand ? Removal.ALWAYS : Removal.IF_UNUSED;
        }
        if (unit.getPackageName() != null && unit.getPackageName().toString().equals(qualifier)) {
            // Importing a type from the current package is always redundant: types declared in the current package
            // already shadow import-on-demand declarations (JLS 6.4.1 - an import-on-demand never shadows anything),
            // so the import cannot be disambiguating anything.
            return Removal.ALWAYS;
        }
        return onDemand ? Removal.NEVER : Removal.IF_UNUSED;
    }

    private static boolean isOnDemand(ImportTree importTree) {
        return importTree.getQualifiedIdentifier() instanceof JCFieldAccess
                && ((JCFieldAccess) importTree.getQualifiedIdentifier())
                        .getIdentifier()
                        .contentEquals("*");
    }

    /** Applies the replacements to the given source, and re-format any edited javadoc. */
    private static String applyReplacements(String source, RangeMap<Integer, String> replacements) {
        // save non-empty fixed ranges for reformatting after fixes are applied
        RangeSet<Integer> fixedRanges = TreeRangeSet.create();

        // Apply the fixes in increasing order, adjusting ranges to account for
        // earlier fixes that change the length of the source. The output ranges are
        // needed so we can reformat fixed regions, otherwise the fixes could just
        // be applied in descending order without adjusting offsets.
        StringBuilder sb = new StringBuilder(source);
        int offset = 0;
        for (Map.Entry<Range<Integer>, String> replacement :
                replacements.asMapOfRanges().entrySet()) {
            Range<Integer> range = replacement.getKey();
            String replaceWith = replacement.getValue();
            int start = offset + range.lowerEndpoint();
            int end = offset + range.upperEndpoint();
            sb.replace(start, end, replaceWith);
            if (!replaceWith.isEmpty()) {
                fixedRanges.add(Range.closedOpen(start, end));
            }
            offset += replaceWith.length() - (range.upperEndpoint() - range.lowerEndpoint());
        }
        return sb.toString();
    }
}
