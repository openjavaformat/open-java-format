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

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.Iterables;
import com.google.common.collect.Range;
import com.google.common.collect.RangeSet;
import com.google.common.io.CharSink;
import com.google.common.io.CharSource;
import com.google.errorprone.annotations.Immutable;
import com.palantir.javaformat.CommentsHelper;
import com.palantir.javaformat.FormattingError;
import com.palantir.javaformat.Op;
import com.palantir.javaformat.OpsBuilder;
import com.palantir.javaformat.OpsBuilder.OpsOutput;
import com.palantir.javaformat.Utils;
import com.palantir.javaformat.doc.Comment;
import com.palantir.javaformat.doc.Doc;
import com.palantir.javaformat.doc.DocBuilder;
import com.palantir.javaformat.doc.Level;
import com.palantir.javaformat.doc.NoopSink;
import com.palantir.javaformat.doc.Obs;
import com.palantir.javaformat.doc.Obs.Sink;
import com.palantir.javaformat.doc.State;
import com.sun.tools.javac.file.JavacFileManager;
import com.sun.tools.javac.parser.JavacParser;
import com.sun.tools.javac.parser.ParserFactory;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.Log;
import com.sun.tools.javac.util.Options;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.DiagnosticListener;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardLocation;
import org.jspecify.annotations.Nullable;

/**
 * This is google-java-format, a new Java formatter that follows the Google Java Style Guide quite precisely---to the
 * letter and to the spirit.
 *
 * <p>This formatter uses the javac parser to generate an AST. Because the AST loses information about the non-tokens in
 * the input (including newlines, comments, etc.), and even some tokens (e.g., optional commas or semicolons), this
 * formatter lexes the input again and follows along in the resulting list of tokens. Its lexer splits all
 * multi-character operators (like "&gt;&gt;") into multiple single-character operators. Each non-token is assigned to a
 * token---non-tokens following a token on the same line go with that token; those following go with the next token---
 * and there is a final EOF token to hold final comments.
 *
 * <p>The formatter walks the AST to generate a Greg Nelson/Derek Oppen-style list of formatting {@link Op}s [1--2] that
 * then generates a structured {@link Doc}. Each AST node type has a visitor to emit a sequence of {@link Op}s for the
 * node.
 *
 * <p>Some data-structure operations are easier in the list of {@link Op}s, while others become easier in the
 * {@link Doc}. The {@link Op}s are walked to attach the comments. As the {@link Op}s are generated, missing input
 * tokens are inserted and incorrect output tokens are dropped, ensuring that the output matches the input even in the
 * face of formatter errors. Finally, the formatter walks the {@link Doc} to format it in the given width.
 *
 * <p>This formatter also produces data structures of which tokens and comments appear where on the input, and on the
 * output, to help output a partial reformatting of a slightly edited input.
 *
 * <p>Instances of the formatter are immutable and thread-safe.
 *
 * <p>[1] Nelson, Greg, and John DeTreville. Personal communication.
 *
 * <p>[2] Oppen, Derek C. "Prettyprinting". ACM Transactions on Programming Languages and Systems, Volume 2 Issue 4,
 * Oct. 1980, pp. 465–483.
 */
@Immutable
public final class Formatter {

    static final Range<Integer> EMPTY_RANGE = Range.closedOpen(-1, -1);

    private final JavaFormatterOptions options;
    private final boolean debugMode;
    /** The JDK whose visitor lays out the code: the running one, unless a test names another. */
    private final int visitorVersion;

    @VisibleForTesting
    Formatter(JavaFormatterOptions options, boolean debugMode) {
        this(options, debugMode, getRuntimeVersion());
    }

    /**
     * A formatter that lays out the code with the visitor of JDK {@code visitorVersion}, whatever JDK it runs on, so
     * that a test can check the visitor of an older JDK on a newer one. The command line and the service hand it the
     * version a test gives them.
     */
    Formatter(JavaFormatterOptions options, boolean debugMode, int visitorVersion) {
        this.options = options;
        this.debugMode = debugMode;
        this.visitorVersion = visitorVersion;
    }

    /** A new Formatter instance with default options. */
    public static Formatter create() {
        return new Formatter(JavaFormatterOptions.defaultOptions(), false);
    }

    public static Formatter createFormatter(JavaFormatterOptions options) {
        return new Formatter(options, false);
    }

    /** The options this formatter formats with. */
    JavaFormatterOptions options() {
        return options;
    }

    /**
     * Construct a {@code Formatter} given a Java compilation unit. Parses the code; builds a {@link JavaInput} and the
     * corresponding {@link JavaOutput}.
     *
     * @param javaInput the input, a Java compilation unit
     * @param options the {@link JavaFormatterOptions}
     * @param commentsHelper the {@link CommentsHelper}, used to rewrite comments
     * @param debugMode whether to produce debugging output via {@link DebugRenderer}
     * @param visitorVersion the JDK whose visitor lays out the code, see {@link #visitorFor}
     * @return javaOutput the output produced
     */
    static JavaOutput format(
            final JavaInput javaInput,
            JavaFormatterOptions options,
            CommentsHelper commentsHelper,
            boolean debugMode,
            int visitorVersion,
            @Nullable ParsedSource parsed)
            throws FormatterException {

        var reused = parsed != null && parsed.text().equals(javaInput.getText()) ? parsed.unit() : null;
        JCCompilationUnit unit = reused != null ? reused : parse(new Context(), javaInput.getText());

        // Output the compilation unit.
        javaInput.setCompilationUnit(unit);
        OpsBuilder opsBuilder = new OpsBuilder(javaInput);

        JavaInputAstVisitor visitor = visitorFor(visitorVersion, opsBuilder, options);
        visitor.scan(unit, null);
        opsBuilder.sync(javaInput.getText().length());
        opsBuilder.drain();
        OpsOutput opsOutput = opsBuilder.build();

        // A trailing line comment that came out wrapped did not fit however the code before it was broken. Laid
        // out again by its first word only, as the next run lays out the wrapped comment it reads, it leaves that
        // code as it would be without the comment, and the next run gives the same layout.
        List<Op> ops = withFlatText(opsOutput.ops(), commentsHelper);
        Level doc;
        Sink sink;
        State finalState;
        while (true) {
            doc = new DocBuilder().withOps(ops).build();

            // Don't even allocate all those JSON nodes if we're not going to write it out
            sink = debugMode ? new JsonSink() : new NoopSink();
            finalState = doc.computeBreaks(
                    commentsHelper, options.maxLineLength(), State.startingState(), Obs.createRoot(sink));

            var wrapped = wrappedComments(ops, finalState);
            if (wrapped.isEmpty()) {
                break;
            }
            ops = withFirstWordOnly(ops, wrapped);
        }

        JavaOutput javaOutput = new JavaOutput(javaInput, opsOutput.inputMetadata());
        doc.write(finalState, javaOutput);
        javaOutput.flush();

        if (debugMode) {
            DebugRenderer.render(javaInput, opsOutput, doc, finalState, javaOutput, sink.getOutput());
        }
        return javaOutput;
    }

    /**
     * Parses {@code text} in {@code context}, a new one, with the options {@link #format} parses with.
     * {@link RemoveUnusedImports} parses with it too: formatting reuses its tree, which must be the tree
     * {@link #format} would parse itself.
     */
    static JCCompilationUnit parse(Context context, String text) throws FormatterException {
        Options.instance(context).put("allowStringFolding", "false");
        return parseJcCompilationUnit(context, text);
    }

    /**
     * A source and, when there is one, the tree {@link #parse} gave for it, so that formatting need not parse it
     * again.
     */
    record ParsedSource(String text, @Nullable JCCompilationUnit unit) {}

    /** The comments of {@code ops} that came out of {@code state} wrapped, see {@link Comment#wrappedIn}. */
    private static Set<Comment> wrappedComments(List<Op> ops, State state) {
        var wrapped = new HashSet<Comment>();
        for (var op : ops) {
            if (op instanceof Comment comment && comment.wrappedIn(state)) {
                wrapped.add(comment);
            }
        }
        return wrapped;
    }

    /** {@code ops} with each comment given its flat text by {@code commentsHelper}, see {@link Comment#withFlatText}. */
    private static List<Op> withFlatText(List<Op> ops, CommentsHelper commentsHelper) {
        return ops.stream()
                .map(op -> op instanceof Comment comment ? comment.withFlatText(commentsHelper) : op)
                .toList();
    }

    /** {@code ops} with each of the {@code wrapped} comments laid out by its first word only. */
    private static List<Op> withFirstWordOnly(List<Op> ops, Set<Comment> wrapped) {
        return ops.stream()
                .map(op ->
                        op instanceof Comment comment && wrapped.contains(comment) ? comment.withFirstWordOnly() : op)
                .toList();
    }

    static JCCompilationUnit parseJcCompilationUnit(Context context, String sourceText) throws FormatterException {
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        context.put(DiagnosticListener.class, diagnostics);
        Options.instance(context).put("--enable-preview", "true");
        JCCompilationUnit unit;
        JavacFileManager fileManager = new JavacFileManager(context, true, UTF_8);
        try {
            fileManager.setLocation(StandardLocation.PLATFORM_CLASS_PATH, List.of());
        } catch (IOException e) {
            // impossible
            throw new UncheckedIOException(e);
        }
        SimpleJavaFileObject source = new SimpleJavaFileObject(URI.create("source"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) throws IOException {
                return sourceText;
            }
        };
        Log.instance(context).useSource(source);
        ParserFactory parserFactory = ParserFactory.instance(context);
        JavacParser parser =
                Trees.newParser(parserFactory, sourceText, /*keepDocComments=*/ true, /*keepLineMap=*/ true);
        unit = parser.parseCompilationUnit();
        unit.sourcefile = source;

        Iterable<Diagnostic<? extends JavaFileObject>> errorDiagnostics =
                Iterables.filter(diagnostics.getDiagnostics(), Formatter::errorDiagnostic);
        if (!Iterables.isEmpty(errorDiagnostics)) {
            throw FormatterExceptions.fromJavacDiagnostics(errorDiagnostics);
        }
        return unit;
    }

    @VisibleForTesting
    static int getRuntimeVersion() {
        return Runtime.version().feature();
    }

    /**
     * The visitor that lays out the code on JDK {@code javaVersion}: {@link JavaInputAstVisitor} up to JDK 20, and from
     * JDK 21 the visitor for its syntax. That one is loaded by name, so that its class, built on the syntax trees of
     * JDK 21, is only loaded where the JDK has them.
     */
    @VisibleForTesting
    static JavaInputAstVisitor visitorFor(int javaVersion, OpsBuilder builder, JavaFormatterOptions options) {
        if (javaVersion >= 21) {
            return createVisitor("com.palantir.javaformat.java.java21.Java21InputAstVisitor", builder, options);
        }
        return new JavaInputAstVisitor(builder, options.indentationMultiplier());
    }

    private static JavaInputAstVisitor createVisitor(
            final String className, final OpsBuilder builder, final JavaFormatterOptions options) {
        try {
            return Class.forName(className)
                    .asSubclass(JavaInputAstVisitor.class)
                    .getConstructor(OpsBuilder.class, int.class)
                    .newInstance(builder, options.indentationMultiplier());
        } catch (ReflectiveOperationException e) {
            throw new LinkageError(e.getMessage());
        }
    }

    static boolean errorDiagnostic(Diagnostic<?> input) {
        if (input.getKind() != Diagnostic.Kind.ERROR) {
            return false;
        }
        switch (input.getCode()) {
            case "compiler.err.invalid.meth.decl.ret.type.req" -> {
                // accept constructor-like method declarations that don't match the name of their
                // enclosing class
                return false;
            }
            default -> {}
        }
        return true;
    }

    /**
     * Format the given input (a Java compilation unit) into the output stream.
     *
     * @throws FormatterException if the input cannot be parsed
     */
    public void formatSource(CharSource input, CharSink output) throws FormatterException, IOException {
        // TODO(cushon): proper support for streaming input/output. Input may
        // not be feasible (parsing) but output should be easier.
        output.write(formatSource(input.read()));
    }

    /**
     * Format an input string (a Java compilation unit) into an output string.
     *
     * <p>Leaves import statements untouched.
     *
     * @param input the input string
     * @return the output string
     * @throws FormatterException if the input string cannot be parsed
     */
    public String formatSource(String input) throws FormatterException {
        return formatSource(input, List.of(Range.closedOpen(0, input.length())));
    }

    /**
     * Formats an input string (a Java compilation unit) and fixes imports.
     *
     * <p>Fixing imports includes ordering, spacing, and removal of unused import statements.
     *
     * @param input the input string
     * @return the output string
     * @throws FormatterException if the input string cannot be parsed
     * @see <a href="https://google.github.io/styleguide/javaguide.html#s3.3.3-import-ordering-and-spacing">Google Java
     * Style Guide - 3.3.3 Import ordering and spacing</a>
     */
    public String formatSourceAndFixImports(String input) throws FormatterException {
        var sorted = ImportOrderer.reorderImports(input, options.style());
        var withoutUnused = RemoveUnusedImports.removeUnusedImportsKeepingTree(sorted);
        if (!withoutUnused.text().equals(sorted)) {
            // A comment above the last import is above the class once that import goes. Sorting puts a blank line
            // between it and the imports, which the next run would do otherwise.
            withoutUnused = new ParsedSource(ImportOrderer.reorderImports(withoutUnused.text(), options.style()), null);
        }
        input = withoutUnused.text();
        String formatted = Utils.applyReplacements(
                input, getFormatReplacements(input, List.of(Range.closedOpen(0, input.length())), withoutUnused));
        return formatted.equals(input)
                ? StringWrapper.wrapFormatted(options.maxLineLength(), formatted, this)
                : StringWrapper.wrap(options.maxLineLength(), formatted, this);
    }

    /**
     * Fixes imports (e.g. ordering, spacing, and removal of unused import statements).
     *
     * @param input the input string
     * @return the output string
     * @throws FormatterException if the input string cannot be parsed
     * @see <a href="https://google.github.io/styleguide/javaguide.html#s3.3.3-import-ordering-and-spacing">Google Java
     * Style Guide - 3.3.3 Import ordering and spacing</a>
     */
    public String fixImports(String input) throws FormatterException {
        return ImportOrderer.reorderImports(RemoveUnusedImports.removeUnusedImports(input), options.style());
    }

    /**
     * Format an input string (a Java compilation unit), for only the specified character ranges. These ranges are
     * extended as necessary (e.g., to encompass whole lines).
     *
     * @param input the input string
     * @param characterRanges the character ranges to be reformatted
     * @return the output string
     * @throws FormatterException if the input string cannot be parsed
     */
    public String formatSource(String input, Collection<Range<Integer>> characterRanges) throws FormatterException {
        return Utils.applyReplacements(input, getFormatReplacements(input, characterRanges));
    }

    /**
     * Emit a list of {@link Replacement}s to convert from input to output.
     *
     * @param input the input compilation unit
     * @param characterRanges the character ranges to reformat
     * @return a list of {@link Replacement}s, sorted from low index to high index, without overlaps
     * @throws FormatterException if the input string cannot be parsed
     */
    public List<Replacement> getFormatReplacements(String input, Collection<Range<Integer>> characterRanges)
            throws FormatterException {
        return getFormatReplacements(input, characterRanges, null);
    }

    private List<Replacement> getFormatReplacements(
            String input, Collection<Range<Integer>> characterRanges, @Nullable ParsedSource parsed)
            throws FormatterException {
        var source = parsed != null && parsed.text().equals(input) ? parsed : new ParsedSource(input, null);
        if (TypeUseAnnotations.mayOccurIn(input)) {
            var unit = source.unit() != null ? source.unit() : parse(new Context(), input);
            var moves = new TypeUseAnnotations(unit, input).movesNextToTheirTypes();

            // Before sorting the modifiers, since those on both sides of an annotation can only be sorted once it is
            // out of their way. Like sorting them, it keeps the length of the text, so that the replacements fit the
            // input. Within a move the characters have other positions, so a range that has some of them gets them all.
            source = moves.isEmpty()
                    ? new ParsedSource(input, unit)
                    : new ParsedSource(Utils.applyReplacements(input, moves), null);
            characterRanges = Utils.withWholeSpans(
                    characterRanges,
                    moves.stream().map(Replacement::getReplaceRange).toList());
        }
        JavaInput javaInput = new JavaInput(source.text());

        // TODO(cushon): this is only safe because the modifier ordering doesn't affect whitespace,
        // and doesn't change the replacements that are output. This is not true in general for
        // 'de-linting' changes (e.g. import ordering).
        javaInput = ModifierOrderer.reorderModifiers(javaInput, characterRanges);

        JavaCommentsHelper commentsHelper = new JavaCommentsHelper(javaInput, options);
        JavaOutput javaOutput;
        try {
            javaOutput = format(javaInput, options, commentsHelper, debugMode, visitorVersion, source);
        } catch (FormattingError e) {
            throw new FormatterException(e.diagnostics());
        }
        RangeSet<Integer> tokenRangeSet =
                javaInput.characterRangesToTokenRanges(MarkdownRuns.wholeRuns(javaInput, characterRanges));
        return javaOutput.getFormatReplacements(tokenRangeSet);
    }

    /**
     * Emit the {@link Replacement}s that format the given character ranges and reflow the long strings in the code
     * that formatting them rewrites; the imports, and the strings elsewhere, stay as they are. The command line prints
     * these for {@code --output-replacements}, and {@link FormatterServiceImpl#getFormatReplacements} returns them:
     * in the build's JVM, out of process and with the native binary alike.
     */
    List<Replacement> getFormatAndReflowReplacements(String input, RangeSet<Integer> characterRanges)
            throws FormatterException {
        List<Replacement> replacements = getFormatReplacements(input, characterRanges.asRanges());
        String formatted = Utils.applyReplacements(input, replacements);
        RangeSet<Integer> formattedRanges = StringWrapper.moveRanges(characterRanges, replacements);
        // avoid trying to wrap the input unless the lines needing wrapping are part of the ranges
        if (!StringWrapper.linesNeedWrapping(options.maxLineLength(), formatted, formattedRanges)) {
            return replacements;
        }
        String wrapped = StringWrapper.wrap(options.maxLineLength(), formatted, formattedRanges, this);
        // if no wrapping change happened, return the initial replacements
        if (wrapped.equals(formatted)) {
            return replacements;
        }
        return List.of(Replacement.create(0, input.length(), wrapped));
    }
}
