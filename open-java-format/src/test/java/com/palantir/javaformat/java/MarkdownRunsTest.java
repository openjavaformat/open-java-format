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

import java.util.List;
import org.junit.jupiter.api.Test;

final class MarkdownRunsTest {

    @Test
    void theShellLineOfAJBangScriptIsInTheRunAsJavacReadsItButNotAsTheFormatterDoes() throws Exception {
        // javac reads the shell line as the first line of the `///` comment after it, and the imports follow javac;
        // the formatter does not take it for Markdown, and spaces the lines after it without it (#348).
        var shell = "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?";
        var input = new JavaInput(shell + "\n///Says hello.\nclass Hello {}\n");

        assertThat(texts(MarkdownRuns.asJavacReadsThem(input))).containsExactly(List.of(shell, "///Says hello."));
        assertThat(texts(MarkdownRuns.of(input))).containsExactly(List.of("///Says hello."));
    }

    private static List<List<String>> texts(List<List<MarkdownRuns.Line>> runs) {
        return runs.stream()
                .map(run -> run.stream().map(MarkdownRuns.Line::text).toList())
                .toList();
    }
}
