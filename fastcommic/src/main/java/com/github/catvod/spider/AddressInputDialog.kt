package com.github.catvod.spider

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

/**
 * 地址输入弹窗工具类（Kotlin版）
 */
object AddressInputDialog {

    // SP文件名和存储键名（可根据业务需求修改）
    private const val SP_NAME = "commic_plugin"
    private  var KEY_TARGET_ADDRESS = "hsck_final_url"

    /**
     * 显示地址输入弹窗
     * @param context FragmentActivity 的 Context
     */
    fun showAddressInputDialog(context: Context) {
        // 1. 创建输入框并设置样式
        val editText = EditText(context).apply {
            hint = "请输入目标地址"
            isSingleLine = true // 单行输入
            setPadding(60, 40, 60, 40) // 内边距优化显示效果
        }

        // 2. 创建布局容器，设置输入框外边距
        val layout = LinearLayout(context)
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(60, 40, 60, 40)
        }
        layout.addView(editText, params)

        // 3. 构建并显示弹窗
        AlertDialog.Builder(context).apply {
            setTitle("输入hsck目标地址")
            setView(layout)
            // 确定按钮逻辑
            setPositiveButton("确定") { dialog, _ ->
                val address = editText.text.toString().trim()
                // 输入校验
                if (address.isEmpty()) {
                    Toast.makeText(context, "地址不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // 保存到SP
                saveAddressToSP(context, address)
                Toast.makeText(context, "地址保存成功", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            // 取消按钮逻辑
            setNegativeButton("取消") { dialog, _ ->
                dialog.dismiss()
            }
            // 构建弹窗并设置特性
            create().apply {
                setCanceledOnTouchOutside(false) // 点击外部不关闭
                show()
            }
        }
    }

    /**
     * 将地址保存到SharedPreferences
     * @param context 上下文
     * @param address 要保存的地址
     */
    private fun saveAddressToSP(context: Context, address: String) {
        val sp: SharedPreferences = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(KEY_TARGET_ADDRESS, address).apply() // 异步提交（推荐）
    }

    /**
     * 对外提供获取已保存地址的方法
     * @param context 上下文
     * @return 已保存的目标地址，无则返回空字符串
     */
    fun getSavedAddress(context: Context): String {
        val sp: SharedPreferences = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        return sp.getString(KEY_TARGET_ADDRESS, "") ?: ""
    }
}