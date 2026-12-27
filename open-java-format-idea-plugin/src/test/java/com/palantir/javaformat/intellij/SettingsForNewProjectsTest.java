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

import static com.google.common.collect.MoreCollectors.onlyElement;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import com.intellij.configurationStore.StoreUtil;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ex.ConfigurableExtensionPointUtil;
import com.intellij.openapi.options.ex.ConfigurableWrapper;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ex.ProjectManagerEx;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.EdtTestUtil;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.IdeaProjectTestFixture;
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory;
import com.intellij.ui.SimpleColoredComponent;
import com.palantir.javaformat.intellij.PalantirJavaFormatSettings.StoredSettings;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JTextArea;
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

    private final Disposable untilTheTestEnds = Disposer.newDisposable();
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
        Disposer.dispose(untilTheTestEnds);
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
    void newProjectsFormatInsideTheIdeUnlessThePageSaysOtherwise() throws Throwable {
        onThePage(page -> button(page, "Enable open-java-format").setSelected(true));

        withANewProject(settings -> {
            assertThat(settings.isEnabled()).isTrue();
            assertThat(settings.getFormatterMode()).isEqualTo(FormatterMode.IN_PROCESS);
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

    @Test
    void newProjectsCanRunTheFormatterOnTheirOwnSdk() throws Throwable {
        // The default project has no SDK, which says nothing of the projects created from it.
        assertThat(ProjectRootManager.getInstance(defaultProject).getProjectSdk())
                .isNull();
        TestJdks.register("temurin-17", dir, "Eclipse Temurin 17.0.9", untilTheTestEnds);

        onThePage(page -> {
            button(page, "Enable open-java-format").setSelected(true);
            button(page, "In a separate JVM").setSelected(true);
            var jdk = only(page, JComboBox.class);
            select(jdk, "Project SDK  of each new project");
            assertThat(only(page, JTextArea.class).getText())
                    .isEqualTo("The SDK of each new project, or the IDE's runtime where the formatter cannot run on"
                            + " that SDK");

            // A JDK of the IDE's is known here as well as in any project.
            select(jdk, "temurin-17  Java 17");
            assertThat(drawn(jdk, jdk.getSelectedItem())).isEqualTo("Project SDK  of each new project");
        });

        withANewProject(settings -> {
            assertThat(settings.getFormatterMode()).isEqualTo(FormatterMode.JVM);
            assertThat(settings.getJvmJdk()).isEqualTo(new FormatterJdk.ProjectSdk());
        });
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

    private static void select(JComboBox<?> list, String text) {
        var index = IntStream.range(0, list.getItemCount())
                .filter(item -> text.equals(drawn(list, list.getItemAt(item))))
                .findFirst()
                .orElseThrow();
        list.setSelectedIndex(index);
    }

    /** As the list draws the item, with what stands beside its name in grey. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String drawn(JComboBox list, Object item) {
        var drawn = (SimpleColoredComponent)
                list.getRenderer().getListCellRendererComponent(new JList<>(), item, 0, false, false);
        return drawn.getCharSequence(false).toString();
    }

    private static <T extends Component> T only(Component root, Class<T> type) {
        return components(root).filter(type::isInstance).map(type::cast).collect(onlyElement());
    }

    private static AbstractButton button(Component root, String text) {
        return components(root)
                .filter(AbstractButton.class::isInstance)
                .map(AbstractButton.class::cast)
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow();
    }

    private static Stream<Component> components(Component root) {
        var children = root instanceof Container container
                ? Arrays.stream(container.getComponents()).flatMap(SettingsForNewProjectsTest::components)
                : Stream.<Component>empty();
        return Stream.concat(Stream.of(root), children);
    }
}
