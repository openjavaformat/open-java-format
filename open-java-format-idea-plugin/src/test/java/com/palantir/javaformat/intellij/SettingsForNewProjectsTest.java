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

package com.palantir.javaformat.intellij;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import com.intellij.configurationStore.StoreUtil;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ex.ConfigurableExtensionPointUtil;
import com.intellij.openapi.options.ex.ConfigurableWrapper;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ex.ProjectManagerEx;
import com.intellij.testFramework.EdtTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.IdeaProjectTestFixture;
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory;
import com.palantir.javaformat.intellij.PalantirJavaFormatSettings.StoredSettings;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Stream;
import javax.swing.AbstractButton;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The settings page under New Projects Setup, Settings for New Projects. It edits the settings of the IDE's default
 * project, which the IDE copies into the .idea of every project it creates.
 */
final class SettingsForNewProjectsTest {

    @TempDir
    private Path dir;

    private IdeaProjectTestFixture fixture;
    private Project defaultProject;
    private PalantirJavaFormatSettings defaultSettings;

    @BeforeEach
    void setUp() throws Throwable {
        fixture = IdeaTestFixtureFactory.getFixtureFactory()
                .createLightFixtureBuilder(
                        new DefaultLightProjectDescriptor(), getClass().getName())
                .getFixture();
        EdtTestUtil.runInEdtAndWait(fixture::setUp);
        defaultProject = ProjectManager.getInstance().getDefaultProject();
        defaultSettings = PalantirJavaFormatSettings.getInstance(defaultProject);
        defaultSettings.loadState(new StoredSettings());
    }

    @AfterEach
    void tearDown() throws Throwable {
        // The default project outlives a test, and the IDE keeps it in a file.
        defaultSettings.loadState(new StoredSettings());
        saveTheDefaultProject();
        EdtTestUtil.runInEdtAndWait(fixture::tearDown);
    }

    @Test
    void isOfferedForNewProjects() {
        // What the settings dialog lists for a project: for the default one, only the pages that allow it.
        assertThat(ConfigurableExtensionPointUtil.getConfigurables(defaultProject, false, true))
                .filteredOn(ConfigurableWrapper.class::isInstance)
                .extracting(page -> ((ConfigurableWrapper) page).getId())
                .contains("open-java-format.settings");
    }

    @Test
    void newProjectsTakeWhatThePageSays() throws Throwable {
        onThePage(page -> {
            button(page, "Enable open-java-format").setSelected(true);
            button(page, "In a separate JVM").setSelected(true);
        });

        withANewProject(settings -> {
            assertThat(settings.isEnabled()).isTrue();
            assertThat(settings.getFormatterMode()).isEqualTo(FormatterMode.JVM);
        });
    }

    @Test
    void newProjectsStartWithItOffOnceItIsUntickedAgain() throws Throwable {
        onThePage(page -> button(page, "Enable open-java-format").setSelected(true));
        onThePage(page -> {
            assertThat(button(page, "Enable open-java-format").isSelected()).isTrue();
            button(page, "Enable open-java-format").setSelected(false);
        });

        withANewProject(settings -> assertThat(settings.isEnabled()).isFalse());
    }

    private interface Check<T> {
        void accept(T value) throws Exception;
    }

    /** Opens the page of the default project, as the IDE creates it, lets the test change it, and applies it. */
    private void onThePage(Check<Component> changes) throws Throwable {
        var page = Configurable.PROJECT_CONFIGURABLE.getExtensions(defaultProject).stream()
                .filter(extension -> "open-java-format.settings".equals(extension.id))
                .findFirst()
                .orElseThrow();
        EdtTestUtil.runInEdtAndWait(() -> {
            var configurable = requireNonNull(page.createConfigurable());
            try {
                var component = requireNonNull(configurable.createComponent());
                configurable.reset();
                assertThat(configurable.isModified()).isFalse();
                changes.accept(component);
                assertThat(configurable.isModified()).isTrue();
                configurable.apply();
                assertThat(configurable.isModified()).isFalse();
            } finally {
                configurable.disposeUIResources();
            }
        });
    }

    /** Creates a project as New Project does, and runs what the plugin runs when a project opens. */
    private void withANewProject(Check<PalantirJavaFormatSettings> check) throws Exception {
        saveTheDefaultProject();
        var home = Files.createDirectories(dir.resolve("new-project"));
        var project = requireNonNull(ProjectManagerEx.getInstanceEx()
                .newProject(home, OpenProjectTask.build().asNewProject()));
        try {
            new InitialConfigurationStartupActivity().runActivity(project);
            check.accept(PalantirJavaFormatSettings.getInstance(project));
        } finally {
            EdtTestUtil.runInEdtAndWait(() -> ProjectManagerEx.getInstanceEx().forceCloseProject(project));
        }
    }

    private void saveTheDefaultProject() {
        EdtTestUtil.runInEdtAndWait(() -> StoreUtil.saveSettings(defaultProject, true));
    }

    private static AbstractButton button(Component root, String text) {
        return buttons(root)
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow();
    }

    private static Stream<AbstractButton> buttons(Component root) {
        if (root instanceof AbstractButton button) {
            return Stream.of(button);
        }
        return root instanceof Container container
                ? Arrays.stream(container.getComponents()).flatMap(SettingsForNewProjectsTest::buttons)
                : Stream.empty();
    }
}
