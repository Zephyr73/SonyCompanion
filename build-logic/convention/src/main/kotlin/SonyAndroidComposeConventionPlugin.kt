import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

class SonyAndroidComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

            extensions.configure<ComposeCompilerGradlePluginExtension> {
                val stabilityConf = rootProject.layout.projectDirectory.file("app/compose_compiler_config.conf")
                if (stabilityConf.asFile.exists()) {
                    stabilityConfigurationFiles.add(stabilityConf)
                }

                val enableReports = providers.gradleProperty("enableComposeCompilerReports")
                    .map { it.equals("true", ignoreCase = true) }
                    .getOrElse(false)
                if (enableReports) {
                    val outDir = layout.buildDirectory.dir("compose-compiler")
                    reportsDestination.set(outDir)
                    metricsDestination.set(outDir)
                }
            }
        }
    }
}
