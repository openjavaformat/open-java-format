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

package dev.openjavaformat.idea.ui

import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

class SwitchTest : IdeTest() {
    /** Reformat Code runs open-java-format while the plugin is on, and the IDE's own formatter while it is off. */
    @Test
    fun formatsOnlyWhileEnabled() {
        inIde("switch") {
            welcomeScreen().waitFound(2.minutes)
            newProjectWithJavaFile("switch")

            assertThat(reformatted()).isEqualTo(FORMATTED_BY_THE_IDE)

            formatterSettings {
                assertThat(enablePlugin.isSelected()).isFalse()
                assertThat(modes.map { it.present() }).containsOnly(false)
                enablePlugin.check()
                modes.forEach { it.waitFound() }
            }
            assertThat(reformatted()).isEqualTo(FORMATTED)

            formatterSettings {
                assertThat(enablePlugin.isSelected()).isTrue()
                enablePlugin.uncheck()
                modes.forEach { it.waitNotFound() }
            }
            assertThat(reformatted()).isEqualTo(FORMATTED_BY_THE_IDE)
        }
    }

    private companion object {
        val FORMATTED_BY_THE_IDE = """
            package example;

            class Greeting {
                String greet(java.util.List<String> names) {
                    return names.stream().filter(name -> !name.isBlank()).map(String::strip).map(name -> "Hello, " + name).collect(java.util.stream.Collectors.joining("; "));
                }
            }
        """.trimIndent() + "\n"
    }
}
