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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Why {@link TypeUseAnnotations} leaves the annotations of a generic method outside of any class before the type
 * parameters, {@code @Nullable <T> T a(T t)}. Next to the type, {@code <T> @Nullable T a(T t)}, javac rejects them
 * there, though it accepts them in a class. It parses a top-level method twice, first to find out whether it is one,
 * and adds the annotation after the type parameters to the same modifiers both times, so that it "is not a repeatable
 * annotation interface".
 *
 * <p>{@link #javacRejectsAnAnnotationAfterTheTypeParametersOfATopLevelMethod} is here to fail once a newer javac
 * accepts it. Nothing is broken then: limit it to the JDKs before, with {@code max} in {@link EnabledForJreRange}. The
 * exception for these methods can go when those JDKs are out of use (ADR-009, decision 6).
 */
@Execution(ExecutionMode.CONCURRENT)
@EnabledForJreRange(min = JRE.JAVA_25)
final class TypeUseAnnotationsInJavacTest {

    private static final String AFTER_TYPE_PARAMETERS = "<T> @A T a(T t) { return t; }";

    @TempDir
    private Path directory;

    @Test
    void javacRejectsAnAnnotationAfterTheTypeParametersOfATopLevelMethod() throws IOException {
        assertThat(compile(AFTER_TYPE_PARAMETERS))
                .contains("compiler.err.duplicate.annotation.missing.container: Main.A");
    }

    @ParameterizedTest
    @ValueSource(strings = {"@A <T> T a(T t) { return t; }", "class Nested { " + AFTER_TYPE_PARAMETERS + " }"})
    void javacAcceptsItBeforeThemAndInAClass(String member) throws IOException {
        assertThat(compile(member)).isEmpty();
    }

    /** Compiles a compact source file with {@code member}, and returns the errors. */
    private String compile(String member) throws IOException {
        var main = Files.writeString(directory.resolve("Main.java"), """
            @Target(ElementType.TYPE_USE)
            @interface A {}

            %s

            void main() {}
            """.formatted(member));
        var output = new StringWriter();
        var writer = new PrintWriter(output, true);

        // The keys of the messages, which do not depend on the language of the system.
        ToolProvider.findFirst("javac")
                .orElseThrow()
                .run(
                        writer,
                        writer,
                        "-XDrawDiagnostics",
                        "-nowarn",
                        "-proc:none",
                        "-d",
                        directory.toString(),
                        main.toString());
        return output.toString();
    }
}
