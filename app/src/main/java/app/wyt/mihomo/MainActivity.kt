package app.wyt.mihomo

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.error.MarkedYAMLException

class MainActivity : Activity() {
    private lateinit var fileLabel: TextView
    private lateinit var resultLabel: TextView
    private lateinit var preview: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 32, 24, 24)
        }
        val title = TextView(this).apply {
            text = "WyT Mihomo Config"
            textSize = 24f
        }
        fileLabel = TextView(this).apply {
            text = "Файл не выбран"
            textSize = 14f
            setPadding(0, 20, 0, 12)
        }
        val importButton = Button(this).apply {
            text = "Импорт YAML"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, REQUEST_OPEN)
            }
        }
        resultLabel = TextView(this).apply {
            text = "Ожидает файл конфигурации"
            textSize = 16f
            setPadding(0, 18, 0, 12)
        }
        preview = TextView(this).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        root.addView(title)
        root.addView(fileLabel)
        root.addView(importButton)
        root.addView(resultLabel)
        val scroll = ScrollView(this).apply { addView(preview) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_OPEN || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
            require(text.isNotBlank()) { "Файл пустой" }
            require(text.length <= MAX_CONFIG_CHARS) { "Файл слишком большой (лимит 2 МБ)" }

            val options = LoaderOptions().apply {
                setAllowDuplicateKeys(false)
                setMaxAliasesForCollections(50)
            }
            val yaml = Yaml(SafeConstructor(options))
            val parsed = yaml.load<Any?>(text)
            require(parsed is Map<*, *>) { "Корень YAML должен быть объектом с параметрами" }

            val keys = parsed.keys.map { it.toString() }.sorted()
            fileLabel.text = uri.lastPathSegment ?: "Импортирован YAML"
            resultLabel.text = "✓ YAML синтаксически корректен"
            preview.text = "Найденные верхнеуровневые ключи:\n" +
                keys.joinToString("\n") { "• $it" } +
                "\n\nПроверка синтаксиса и структуры верхнего уровня завершена. " +
                "Сетевой профиль не запускается."
        } catch (e: Exception) {
            resultLabel.text = "Ошибка YAML"
            preview.text = formatError(e)
        }
    }

    private fun formatError(error: Exception): String {
        if (error is MarkedYAMLException) {
            val mark = error.problemMark ?: error.contextMark
            if (mark != null) {
                val detail = error.problem ?: error.message ?: "Некорректный YAML"
                return "$detail\n\nСтрока: ${mark.line + 1}, столбец: ${mark.column + 1}"
            }
        }
        return error.message ?: "Не удалось разобрать файл"
    }

    companion object {
        private const val REQUEST_OPEN = 41
        private const val MAX_CONFIG_CHARS = 2 * 1024 * 1024
    }
}
