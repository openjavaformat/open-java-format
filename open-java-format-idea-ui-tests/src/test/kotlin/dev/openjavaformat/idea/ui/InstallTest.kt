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

import com.intellij.driver.sdk.ManualWaitForIndicators
import com.intellij.driver.sdk.isPluginLoaded
import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.accessibleList
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.fileChooser
import com.intellij.driver.sdk.ui.components.settings.openPluginsSettings
import com.intellij.driver.sdk.ui.components.settings.pluginsPage
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.driver.sdk.withRetries
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class InstallTest : IdeTest() {
    /** The plugin installed from its zip on the Plugins page is there after a restart, and formats. */
    @OptIn(ManualWaitForIndicators::class)
    @Test
    fun formatsOnceInstalledFromDisk() {
        val ide = newIde("install")

        ide.run("install") {
            welcomeScreen().waitFound(2.minutes)
            assertThat(isPluginLoaded(PLUGIN)).isFalse()

            // The welcome screen is a project, and the IDE looks for sources in it. If the Plugins page opens on top of
            // that, the installation and the project's setup wait for each other for good.
            waitForIndicators(2.minutes)

            openPluginsSettings()
            welcomeScreen().pluginsPage {
                waitFound(30.seconds)
                openGearSettingsPopup().accessibleList().clickItem("Install Plugin from Disk")
                ui.fileChooser({ byAccessibleName("Choose Plugin File") }) {
                    // The dialog selects a folder of its own some time after it opens, or never. If that comes after
                    // the file is chosen, OK does nothing and the dialog stays: the file has to be chosen again.
                    withRetries("Choose the plugin's zip", times = 3) {
                        openPath(pluginZip)
                        waitNotFound(15.seconds)
                    }
                }
                ui.dialog(title = "Third-Party Plugins Notice") {
                    waitFound(30.seconds)
                    pressButton("Accept")
                }
                checkAnyRestartBtnForPlugin(PLUGIN)
            }
            ui.dialog(title = "Plugins") {
                okButton.click()
                waitNotFound(30.seconds)
            }
        }

        // The IDE is closed and started here, and not with its Restart button: the test is connected to one process.
        val log = ide.run("restarted") {
            welcomeScreen().waitFound(2.minutes)
            assertThat(isPluginLoaded(PLUGIN)).isTrue()

            newProjectWithJavaFile("installed")
            formatterSettings { enablePlugin.check() }
            assertThat(reformatted()).isEqualTo(FORMATTED)
        }

        assertThat(log)
            .anyMatch { "using in-process formatter" in it }
            .noneMatch { "in a JVM of its own" in it }
    }

    private companion object {
        /** The plugin's id, and its name. */
        const val PLUGIN = "open-java-format"
    }
}
