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

class ModesTest : IdeTest() {
    /**
     * The IDE process and a separate JVM both format, each when it is chosen. The native binary is only offered: the
     * version this build made is not on Maven Central, which the plugin would download it from.
     */
    @Test
    fun formatsInTheChosenMode() {
        val log = inIde("modes") {
            welcomeScreen().waitFound(2.minutes)
            newProjectWithJavaFile("modes")

            formatterSettings {
                enablePlugin.check()
                assertThat(inIdeProcess.isSelected).isTrue()
            }
            assertThat(reformatted()).isEqualTo(FORMATTED)

            formatterSettings { inSeparateJvm.click() }
            assertThat(reformatted()).isEqualTo(FORMATTED)

            openFormatterSettings().apply {
                nativeBinary.click()
                x { byText("No embedded version.") }.waitFound()
                x { byText("Download") }.waitFound()
                okButton.click()
                x { contains(byVisibleText("Download the embedded version or choose a binary")) }.waitFound()
                cancelButton.click()
                waitNotFound()
            }
            openFormatterSettings().apply {
                assertThat(inSeparateJvm.isSelected).isTrue()
                cancelButton.click()
                waitNotFound()
            }
        }

        // The text is the same in every mode, so only the log tells which one ran.
        assertThat(log.mapNotNull { Regex("using (in-process|Java-based|native)").find(it)?.groupValues[1] })
            .containsExactly("in-process", "Java-based")
        assertThat(log).noneMatch { "in a JVM of its own" in it }
    }
}
