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

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.spi.ToolProvider;
import org.eclipse.jdt.core.compiler.batch.BatchCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A known limitation of the Eclipse compiler, ecj, which Eclipse and the Java extension of VS Code use. On a generic
 * method {@link TypeUseAnnotations} puts JetBrains' annotations next to the type, {@code public <T> @NotNull T a(T t)},
 * as it does JSpecify's. javac takes them there as it does before the type parameters,
 * {@code public @NotNull <T> T a(T t)}. ecj does not:
 *
 * <ul>
 *   <li>it rejects an annotation that does not apply to types, as JetBrains' did not before they got {@code TYPE_USE}:
 *       version 13.0, which the Kotlin standard library still brings, and annotations-java5;
 *   <li>it takes one that does, as JetBrains' do now, for one of the type only, and the method loses it;
 *   <li>it therefore rejects that one too if the type is written with a dot, {@code Map.Entry<T, T>} or
 *       {@code java.util.List<T>}, where an annotation of the type belongs after the last dot.
 * </ul>
 *
 * <p>Three tests expect this of ecj: {@link #ecjRejectsAnAnnotationOfDeclarationsNextToTheType},
 * {@link #ecjTakesAnAnnotationNextToTheTypeFromTheMethod} and {@link #ecjRejectsAnAnnotationNextToATypeWithADot}. They
 * are here to fail once a newer ecj treats the two places alike, see
 * <a href="https://github.com/eclipse-jdt/eclipse.jdt.core/issues/271">eclipse.jdt.core#271</a>. Nothing is broken
 * then: the limitation is gone, and so can be these tests and the note in the documentation (ADR-009, decision 7).
 */
@Execution(ExecutionMode.CONCURRENT)
final class TypeUseAnnotationsInEcjTest {

    private static final String BEFORE_TYPE_PARAMETERS = "public @NotNull <T> T a(T t)";
    private static final String NEXT_TO_TYPE = "public <T> @NotNull T a(T t)";

    /** The targets of JetBrains' annotations without and with {@code TYPE_USE}. */
    private static final String OF_DECLARATIONS = "METHOD, FIELD, PARAMETER, LOCAL_VARIABLE";

    private static final String OF_DECLARATIONS_AND_TYPES = OF_DECLARATIONS + ", TYPE_USE";

    @TempDir
    private Path directory;

    @Test
    void ecjRejectsAnAnnotationOfDeclarationsNextToTheType() throws IOException {
        assertThat(compile(Compiler.ECJ, OF_DECLARATIONS, NEXT_TO_TYPE))
                .contains("The annotation @NotNull is disallowed for this location");
    }

    @Test
    void ecjTakesAnAnnotationNextToTheTypeFromTheMethod() throws Exception {
        assertThat(compile(Compiler.ECJ, OF_DECLARATIONS_AND_TYPES, NEXT_TO_TYPE))
                .isEmpty();
        assertThat(annotationsOfMethod()).isEmpty();
        assertThat(annotationsOfReturnType()).containsExactly("NotNull");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        Map.Entry<T, T>   | Type annotations are not allowed on type names used to access static members
        java.util.List<T> | Illegally placed annotation
        """)
    void ecjRejectsAnAnnotationNextToATypeWithADot(String type, String message) throws IOException {
        var beforeTypeParameters = "public @NotNull <T> %1$s a(%1$s t)".formatted(type);
        var nextToType = "public <T> @NotNull %1$s a(%1$s t)".formatted(type);

        assertThat(compile(Compiler.ECJ, OF_DECLARATIONS_AND_TYPES, nextToType)).contains(message);
        assertThat(compile(Compiler.ECJ, OF_DECLARATIONS_AND_TYPES, beforeTypeParameters))
                .isEmpty();
        assertThat(compile(Compiler.JAVAC, OF_DECLARATIONS_AND_TYPES, nextToType))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {OF_DECLARATIONS, OF_DECLARATIONS_AND_TYPES})
    void javacAcceptsAnAnnotationNextToTheType(String targets) throws Exception {
        assertThat(compile(Compiler.JAVAC, targets, NEXT_TO_TYPE)).isEmpty();
        assertThat(annotationsOfMethod()).containsExactly("NotNull");
    }

    @ParameterizedTest
    @ValueSource(strings = {OF_DECLARATIONS, OF_DECLARATIONS_AND_TYPES})
    void ecjAcceptsAnAnnotationBeforeTheTypeParameters(String targets) throws Exception {
        assertThat(compile(Compiler.ECJ, targets, BEFORE_TYPE_PARAMETERS)).isEmpty();
        assertThat(annotationsOfMethod()).containsExactly("NotNull");
    }

    @Test
    void formatterPutsTheAnnotationNextToTheType() throws FormatterException {
        assertThat(Formatter.create().formatSource(source(BEFORE_TYPE_PARAMETERS)))
                .contains(NEXT_TO_TYPE);
    }

    private enum Compiler {
        ECJ,
        JAVAC;

        void run(PrintWriter output, String... arguments) {
            switch (this) {
                case ECJ -> BatchCompiler.compile(arguments, output, output, null);
                case JAVAC -> ToolProvider.findFirst("javac").orElseThrow().run(output, output, arguments);
            }
        }
    }

    /** Compiles a class with {@code method} and an annotation with {@code targets}, and returns the errors. */
    private String compile(Compiler compiler, String targets, String method) throws IOException {
        // Kept at run time, unlike JetBrains' own, for reflection to find it.
        var notNull = Files.writeString(directory.resolve("NotNull.java"), """
            package org.jetbrains.annotations;

            import static java.lang.annotation.ElementType.*;

            import java.lang.annotation.*;

            @Retention(RetentionPolicy.RUNTIME)
            @Target({%s})
            public @interface NotNull {}
            """.formatted(targets));
        var a = Files.writeString(directory.resolve("A.java"), source(method));
        var output = new StringWriter();

        compiler.run(
                new PrintWriter(output, true),
                "--release",
                "21",
                "-proc:none",
                "-nowarn",
                "-d",
                directory.toString(),
                notNull.toString(),
                a.toString());
        return output.toString();
    }

    private static String source(String method) {
        return """
            import java.util.Map;
            import org.jetbrains.annotations.NotNull;

            public class A {
                %s {
                    return t;
                }
            }
            """.formatted(method);
    }

    /** The annotations that the compiled method itself has, and not its type. */
    private List<String> annotationsOfMethod() throws IOException, ReflectiveOperationException {
        return annotationsOf(method -> method);
    }

    private List<String> annotationsOfReturnType() throws IOException, ReflectiveOperationException {
        return annotationsOf(Method::getAnnotatedReturnType);
    }

    private List<String> annotationsOf(Function<Method, AnnotatedElement> element)
            throws IOException, ReflectiveOperationException {
        try (var compiled = new URLClassLoader(new URL[] {directory.toUri().toURL()}, null)) {
            var method = compiled.loadClass("A").getMethod("a", Object.class);

            return Arrays.stream(element.apply(method).getAnnotations())
                    .map(annotation -> annotation.annotationType().getSimpleName())
                    .toList();
        }
    }
}
