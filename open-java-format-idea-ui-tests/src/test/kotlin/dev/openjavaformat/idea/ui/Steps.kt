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

import com.intellij.driver.client.Driver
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
import com.intellij.driver.sdk.ui.components.elements.JCheckBoxUi
import com.intellij.driver.sdk.ui.components.elements.JRadioButtonUi
import com.intellij.driver.sdk.ui.components.elements.checkBoxWithName
import com.intellij.driver.sdk.ui.components.elements.radioButton
import com.intellij.driver.sdk.ui.components.settings.SettingsDialogUiComponent
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForIndicators
import org.assertj.core.api.Assertions.assertThat
import kotlin.io.path.Path
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// What the tests do in the IDE, step by step.

/** A file that open-java-format and the IDE's own formatter format differently. */
internal val UNFORMATTED = """
    package example;
    class Greeting{
    String greet(java.util.List<String> names){return names.stream().filter(name->!name.isBlank()).map(String::strip).map(name->"Hello, "+name).collect(java.util.stream.Collectors.joining("; "));}}
""".trimIndent() + "\n"

/** [UNFORMATTED] as open-java-format formats it. */
internal val FORMATTED = """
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

/** Changes the plugin's settings for new projects on the welcome screen. */
internal fun Driver.formatterSettingsForNewProjects(change: SettingsDialogUiComponent.() -> Unit) {
    invokeAction("TemplateProjectProperties", now = false)
    welcomeScreen().settingsDialog { openFormatterPage() }.apply(change).confirm()
}

/** Changes the plugin's settings of the open project. */
internal fun Driver.formatterSettings(change: SettingsDialogUiComponent.() -> Unit) {
    openFormatterSettings().apply(change).confirm()
}

/** Opens the plugin's settings of the open project, and leaves the dialog open. */
internal fun Driver.openFormatterSettings(): SettingsDialogUiComponent {
    invokeAction("ShowSettings", now = false)
    return ideFrame().settingsDialog { openFormatterPage() }
}

private fun SettingsDialogUiComponent.openFormatterPage() {
    waitFound(30.seconds)
    openTreeSettingsSection("Tools", "open-java-format Settings")
    enablePlugin.waitFound(10.seconds)
}

private fun SettingsDialogUiComponent.confirm() {
    okButton.click()
    waitNotFound(30.seconds)
}

internal val SettingsDialogUiComponent.enablePlugin: JCheckBoxUi
    get() = checkBoxWithName("Enable open-java-format")

internal val SettingsDialogUiComponent.inIdeProcess: JRadioButtonUi
    get() = radioButton { byAccessibleName("In the IDE process") }

internal val SettingsDialogUiComponent.inSeparateJvm: JRadioButtonUi
    get() = radioButton { byAccessibleName("In a separate JVM") }

internal val SettingsDialogUiComponent.nativeBinary: JRadioButtonUi
    get() = radioButton { byAccessibleName("Native binary") }

/** The formatter's modes, on the page only while the plugin is on. */
internal val SettingsDialogUiComponent.modes: List<JRadioButtonUi>
    get() = listOf(inIdeProcess, inSeparateJvm, nativeBinary)

/** Creates an empty project from the welcome screen, and opens [UNFORMATTED] in it. */
// pauseOnIndicators would wait before every step, for the welcome screen too: that is a project, and its background
// task stands still while the settings dialog is open.
@OptIn(ManualWaitForIndicators::class)
internal fun Driver.newProjectWithJavaFile(name: String) {
    // Not through the New button: its menu sometimes closes before the item is clicked.
    invokeAction("NewProject", now = false)
    ui.newProjectDialog {
        waitFound(30.seconds)
        chooseProjectType("Empty Project")
        setProjectName(name)
        createButton.click()
    }

    // By name: until the new project opens, the one open project is the welcome screen.
    waitFor("the new project is open", timeout = 2.minutes) { getOpenProjects().singleOrNull()?.getName() == name }
    val project = singleProject()
    waitForIndicators(project, 5.minutes)
    val file = Path(project.getBasePath()).resolve("Greeting.java")
    file.writeText(UNFORMATTED)
    // Once the IDE has read the directory, it learns of a new file only from the system's file watcher or a
    // refresh in the background, and neither reported this one in time once. This looks on the disk.
    service<VirtualFileManager>().refreshAndFindFileByUrl("file://$file")
    openFile("Greeting.java", project, waitForCodeAnalysis = false)
    // Here and not only in reformatted(), which puts the text back when it is another one.
    assertThat(ideFrame().codeEditor().document.getText()).isEqualTo(UNFORMATTED)
}

/** What Reformat Code makes of [UNFORMATTED] in the open editor, whatever the editor had in it. */
internal fun Driver.reformatted(): String {
    val editor = ideFrame().codeEditor()
    // The document and not editor.text, which looks for the editor in the window again whenever the one it found is
    // not showing.
    val document = editor.document
    if (document.getText() != UNFORMATTED) {
        withWriteAction { document.setText(UNFORMATTED) }
    }
    assertThat(document.getText()).isEqualTo(UNFORMATTED)
    // On the editor itself: the action is disabled while the focus is elsewhere.
    invokeAction("ReformatCode", component = editor.component)
    waitFor("the file is reformatted", timeout = 1.minutes) { document.getText() != UNFORMATTED }
    return document.getText()
}

@Remote("com.intellij.openapi.vfs.VirtualFileManager")
private interface VirtualFileManager {
    fun refreshAndFindFileByUrl(url: String): VirtualFile?
}
