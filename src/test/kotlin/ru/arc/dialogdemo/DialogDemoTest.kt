package ru.arc.dialogdemo

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import ru.arc.config.Config
import java.nio.file.Files

class DialogDemoTest : FreeSpec({
    "untrusted form text remains bounded literal text with useful paragraph breaks" {
        DialogDemoModule.safe("<click:run_command:/op x>Hello</click>\n§c\u0000Bye\t") shouldBe
            "<click:run_command:/op x>Hello</click>\ncBye"
        DialogDemoModule.safe("x".repeat(2000)).length shouldBe 512
    }
    "every showcase entry has a readable title label and tooltip in the shipped nested config" {
        val directory = Files.createTempDirectory("dialog-demo-test")
        try {
            val destination = directory.resolve("modules/dialog-demo.yml")
            Files.createDirectories(destination.parent)
            javaClass.getResourceAsStream("/modules/dialog-demo.yml")!!.use { Files.copy(it, destination) }
            val config = Config(directory, "modules/dialog-demo.yml")
            fun caption(key: String) = withClue(key) {
                config.string(key, "").also { it.isNotBlank() shouldBe true }
            }
            DialogDemoModule.pages.forEach { page ->
                caption("title.$page")
                if (page != "root") {
                    caption("nav.$page")
                    caption("nav.$page-tip")
                }
            }
            caption("intro")
            caption("alignment.sample")
            listOf("back", "close", "submit", "yes", "no").forEach {
                caption(it)
                caption("$it-tip")
            }
            listOf("custom.ack", "custom.result", "inputs.result", "callback.success").forEach {
                val resultTitle = caption(it)
                resultTitle shouldNotContain "%lines%"
                resultTitle shouldNotContain "\n"
            }
        } finally { directory.toFile().deleteRecursively() }
    }
})
