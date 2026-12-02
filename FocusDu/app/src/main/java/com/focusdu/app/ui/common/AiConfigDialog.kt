package com.focusdu.app.ui.common

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.focusdu.app.R
import com.focusdu.app.ai.AiSettingsSnapshot

/**
 * DeepSeek 配置弹窗（X38）——首页 / P07 / P12 共用的唯一入口。
 * 抽出来之前只有 P12 报告页能配置，用户找不到入口；现在三处都能调。
 *
 * 安全口径不变（见 AiSettings）：API Key 只在本机用 Android Keystore 加密保存，
 * 不入代码/日志/界面回显。key 留空 = 保留已存 Key；填空白串 = 清除。
 */
object AiConfigDialog {

    /**
     * @param settings 当前配置快照（决定 Key 输入框的提示文案）
     * @param onSave 返回 true 表示保存成功（弹窗关掉），false 保持打开
     */
    fun show(
        context: Context,
        settings: AiSettingsSnapshot,
        onSave: (apiKey: String?, model: String, endpoint: String) -> Boolean,
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }

        val endpointInput = EditText(context).apply {
            hint = context.getString(R.string.p12_ai_endpoint_label)
            setText(settings.endpoint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        val keyInput = EditText(context).apply {
            hint = context.getString(
                if (settings.configured) R.string.p12_ai_key_existing_hint
                else R.string.p12_ai_key_new_hint,
            )
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val modelInput = EditText(context).apply {
            hint = context.getString(R.string.p12_ai_model_label)
            setText(settings.model)
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }

        panel.addView(endpointInput)
        panel.addView(keyInput)
        panel.addView(modelInput)

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.p12_ai_config_title)
            .setView(panel)
            .setNegativeButton(R.string.p12_ai_cancel, null)
            .setPositiveButton(R.string.p12_ai_save, null)
            .create()

        dialog.setOnShowListener {
            // 手动接管保存：保存失败（比如 Key 格式校验不过）时保持弹窗打开
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val enteredKey = keyInput.text?.toString()?.trim().orEmpty()
                val apiKey = when {
                    enteredKey.isNotEmpty() -> enteredKey     // 新 Key
                    settings.configured -> null               // 留空 = 沿用已存 Key
                    else -> ""                                // 从未配置且留空 = 明确清除（等同未配置）
                }
                val ok = onSave(apiKey, modelInput.text?.toString().orEmpty(), endpointInput.text?.toString().orEmpty())
                if (ok) {
                    if (settings.configured && enteredKey.isEmpty()) {
                        android.widget.Toast.makeText(
                            context, R.string.p12_ai_key_kept, android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
}