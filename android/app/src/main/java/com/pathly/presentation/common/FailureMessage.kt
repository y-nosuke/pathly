package com.pathly.presentation.common

import com.pathly.util.Logger

/**
 * 失敗を画面に出す一言（「〜できませんでした」）。例外の中身は利用者には読めないので画面には出さず、ログにだけ残す
 * （→ docs/designs/ui.md の「文言」）。
 */
internal fun failureMessage(text: String, cause: Throwable): String {
  logger.w(text, cause)
  return text
}

private val logger = Logger("UserMessage")
