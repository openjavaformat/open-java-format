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

class NewProjectTest : IdeTest() {
    /** The plugin turned on in Settings for New Projects formats a project created after that (#374). */
    @Test
    fun formatsWithTheSettingsForNewProjects() {
        val log = inIde("new-project") {
            welcomeScreen().waitFound(2.minutes)
            formatterSettingsForNewProjects { enablePlugin.check() }
            newProjectWithJavaFile("fresh")
            assertThat(reformatted()).isEqualTo(FORMATTED)
        }

        // The page was left at its default mode. Where that cannot run, the plugin formats in a JVM of its own, with
        // the same result, and only the log tells.
        assertThat(log)
            .anyMatch { "using in-process formatter" in it }
            .noneMatch { "in a JVM of its own" in it }
    }
}
