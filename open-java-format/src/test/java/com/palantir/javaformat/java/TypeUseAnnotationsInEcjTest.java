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
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.spi.ToolProvider;
import org.eclipse.jdt.core.compiler.batch.BatchCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The reason why {@link TypeUseAnnotations} moves JetBrains' annotations only up to the type parameters of a method,
 * {@code public @NotNull <T> T a(T t)}, and not next to the type, {@code public <T> @NotNull T a(T t)}, where they
 * would logically belong and where JSpecify's go. javac treats the two places alike. The Eclipse compiler, ecj, which
 * Eclipse and the Java extension of VS Code use, does not:
 *
 * <ul>
 *   <li>it rejects an annotation next to the type that does not apply to types, as JetBrains' did not before they got
 *       {@code TYPE_USE}: version 13.0, which the Kotlin standard library still brings, and annotations-java5;
 *   <li>it takes one that does, as JetBrains' do now, for one of the type only, and the method loses it.
 * </ul>
 *
 * <p>Two tests expect this of ecj: {@link #ecjRejectsAnAnnotationOfDeclarationsNextToTheType} and
 * {@link #ecjTakesAnAnnotationNextToTheTypeFromTheMethod}. They are here to fail once a newer ecj treats the two places
 * alike, see <a href="https://github.com/eclipse-jdt/eclipse.jdt.core/issues/271">eclipse.jdt.core#271</a>. Nothing is
 * broken then: when both fail, moving JetBrains' annotations next to the type can be considered again (ADR-009,
 * decision 7).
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
    void formatterPutsTheAnnotationBeforeTheTypeParameters() throws FormatterException {
        assertThat(Formatter.create().formatSource(source("@NotNull public <T> T a(T t)")))
                .contains(BEFORE_TYPE_PARAMETERS);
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

    /** Compiles a class with {@code method} and an annotation with {@code targets}, and returns what is reported. */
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
                "-d",
                directory.toString(),
                notNull.toString(),
                a.toString());
        return output.toString();
    }

    private static String source(String method) {
        return """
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
        try (var compiled = new URLClassLoader(new URL[] {directory.toUri().toURL()}, null)) {
            var method = compiled.loadClass("A").getMethod("a", Object.class);

            return Arrays.stream(method.getAnnotations())
                    .map(annotation -> annotation.annotationType().getSimpleName())
                    .toList();
        }
    }
}
