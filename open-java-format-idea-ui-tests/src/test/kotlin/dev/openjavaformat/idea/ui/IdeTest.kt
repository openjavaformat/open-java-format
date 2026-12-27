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
import com.intellij.ide.starter.ci.CIServer
import com.intellij.ide.starter.ci.NoCIServer
import com.intellij.ide.starter.di.di
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.path.GlobalPaths
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.NoProject
import com.intellij.ide.starter.runner.Starter
import com.intellij.platform.testFramework.teamCity.TeamCityReporter.SyntheticTestKind
import com.intellij.platform.testFramework.teamCity.TeamCityReporter.TestMetadata
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import org.assertj.core.api.Assertions.assertThat
import org.kodein.di.DI
import org.kodein.di.bindSingleton
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.Path
import kotlin.io.path.readLines
import kotlin.time.Duration.Companion.minutes

/** Starts IntelliJ IDEA with no project open, by default with the plugin this build made installed in it. */
abstract class IdeTest {
    private val ideErrors = CopyOnWriteArrayList<String>()

    private val home = Path(System.getProperty("ui.tests.home"))

    init {
        di = DI {
            extend(di)
            // Starter would put the IDE it downloads, and the logs, next to the sources.
            bindSingleton<GlobalPaths>(overrides = true) { object : GlobalPaths(home) {} }
            // Starter finds the exceptions in the IDE's log but only prints them.
            bindSingleton<CIServer>(overrides = true) { RecordingCiServer(ideErrors) }
        }
    }

    /** The zip with the plugin this build made. */
    protected val pluginZip = Path(System.getProperty("plugin.zip"))

    /** Runs [scenario] in a new IDE with the plugin in it, as [run] does. */
    protected fun inIde(name: String, scenario: Driver.() -> Unit): List<String> {
        val ide = newIde(name)
        PluginConfigurator(ide).installPluginFromPath(pluginZip)
        return ide.run(scenario = scenario)
    }

    /** An IDE with settings of its own and without the plugin. */
    protected fun newIde(name: String): IDETestContext = Starter.newContext(
        testName = name,
        testCase = TestCase(IdeInfo.IdeaUltimate, NoProject).withBuildNumber(System.getProperty("idea.build")),
    ).applyVMOptionsPatch {
        withXmx(2048)
        addSystemProperty("idea.trust.all.projects", true)
        addSystemProperty("ide.show.tips.on.startup.default.value", false)
    }

    /**
     * Starts the IDE, runs [scenario] in it, closes it, and fails if the plugin's code threw an exception meanwhile.
     * Returns the lines of the IDE's log with the plugin's "open-java-format: " in them.
     *
     * An IDE that runs again keeps its settings and its plugins, and needs another [launchName], which the logs are
     * under.
     */
    protected fun IDETestContext.run(launchName: String = "", scenario: Driver.() -> Unit): List<String> {
        // On a failure Starter leaves a screenshot and the tree of the components among the IDE's logs.
        // It kills the IDE after 10 minutes by default, less than a scenario's waits can add up to.
        val run = runIdeWithDriver(runTimeout = 20.minutes, launchName = launchName)
            .useDriverAndCloseIde(block = scenario)

        assertThat(ideErrors).describedAs("the plugin's exceptions in the IDE's log").isEmpty()
        return run.runContext.logsDir.resolve("idea.log").readLines().filter { "open-java-format: " in it }
    }

    private class RecordingCiServer(private val errors: MutableList<String>) : CIServer by NoCIServer {
        override fun reportTestFailure(
            testName: String,
            message: String,
            details: String,
            linkToLogs: String?,
            kind: SyntheticTestKind,
            generifyTestName: Boolean,
            additionalMetadata: List<TestMetadata>,
        ) {
            // The IDE's own exceptions, and its freezes, which come without a stack trace, say nothing about the plugin.
            if ("com.palantir.javaformat" in details) {
                errors.add("$testName\n$details")
            } else {
                println("Not the plugin's error: $testName\n$details")
            }
        }
    }
}
