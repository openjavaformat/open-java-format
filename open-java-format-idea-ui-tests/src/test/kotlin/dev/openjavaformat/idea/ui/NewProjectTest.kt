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

import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.ManualWaitForIndicators
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.dialogs.newProjectDialog
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.checkBoxWithName
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForIndicators
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class NewProjectTest : IdeTest() {
    /** The plugin turned on in Settings for New Projects formats a project created after that (#374). */
    @Test
    // pauseOnIndicators would wait before every step, for the welcome screen too: that is a project, and its background
    // task stands still while the settings dialog is open.
    @OptIn(ManualWaitForIndicators::class)
    fun formatsWithTheSettingsForNewProjects() {
        val log = inIde("new-project") {
            welcomeScreen().waitFound(2.minutes)
            invokeAction("TemplateProjectProperties", now = false)
            welcomeScreen().settingsDialog {
                waitFound(30.seconds)
                openTreeSettingsSection("Tools", "open-java-format Settings")
                checkBoxWithName("Enable open-java-format").check()
                okButton.click()
                waitNotFound(30.seconds)
            }

            // Not through the New button: its menu sometimes closes before the item is clicked.
            invokeAction("NewProject", now = false)
            ui.newProjectDialog {
                waitFound(30.seconds)
                chooseProjectType("Empty Project")
                setProjectName("fresh")
                createButton.click()
            }

            // By name: until the new project opens, the one open project is the welcome screen.
            waitFor("the new project is open", timeout = 2.minutes) {
                getOpenProjects().singleOrNull()?.getName() == "fresh"
            }
            val project = singleProject()
            waitForIndicators(project, 5.minutes)
            val file = Path(project.getBasePath()).resolve("Greeting.java")
            file.writeText(UNFORMATTED)
            // Once the IDE has read the directory, it learns of a new file only from the system's file watcher or a
            // refresh in the background, and neither reported this one in time once. This looks on the disk.
            service<VirtualFileManager>().refreshAndFindFileByUrl("file://$file")
            openFile("Greeting.java", project, waitForCodeAnalysis = false)
            ideFrame {
                val editor = codeEditor()
                // The document and not editor.text, which looks for the editor in the window again whenever the one
                // it found is not showing.
                val document = editor.document
                assertThat(document.getText()).isEqualTo(UNFORMATTED)
                // On the editor itself: the action is disabled while the focus is elsewhere.
                invokeAction("ReformatCode", component = editor.component)
                waitFor("the file is reformatted", timeout = 1.minutes) { document.getText() != UNFORMATTED }
                assertThat(document.getText()).isEqualTo(FORMATTED)
            }
        }

        // The page was left at its default mode. Where that cannot run, the plugin formats in a JVM of its own, with
        // the same result, and only the log tells.
        assertThat(log)
            .anyMatch { "using in-process formatter" in it }
            .noneMatch { "in a JVM of its own" in it }
    }

    @Remote("com.intellij.openapi.vfs.VirtualFileManager")
    private interface VirtualFileManager {
        fun refreshAndFindFileByUrl(url: String): VirtualFile?
    }

    private companion object {
        val UNFORMATTED = """
            package example;
            class Greeting{
            String greet(java.util.List<String> names){return names.stream().filter(name->!name.isBlank()).map(String::strip).map(name->"Hello, "+name).collect(java.util.stream.Collectors.joining("; "));}}
        """.trimIndent() + "\n"

        // The IDE's own formatter keeps the chain on one line.
        val FORMATTED = """
            package example;

            class Greeting {
                String greet(java.util.List<String> names) {
                    return names.stream()
                            .filter(name -> !name.isBlank())
                            .map(String::strip)
                            .map(name -> "Hello, " + name)
                            .collect(java.util.stream.Collectors.joining("; "));
                }
            }
        """.trimIndent() + "\n"
    }
}
