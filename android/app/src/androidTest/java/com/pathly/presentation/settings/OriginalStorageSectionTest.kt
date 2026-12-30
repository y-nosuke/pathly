package com.pathly.presentation.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pathly.ui.theme.PathlyAndroidTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** → docs/specs/photos.md の「保存先の設定」 */
@RunWith(AndroidJUnit4::class)
class OriginalStorageSectionTest {
  @get:Rule
  val composeTestRule = createComposeRule()

  private fun setSummary(state: OriginalStorageUiState) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        Column { OriginalStorageSummary(state = state, onEdit = {}, onCheck = {}, onDelete = {}, onSendOnMobileChange = {}) }
      }
    }
  }

  private fun setForm(form: StorageForm) {
    composeTestRule.setContent {
      PathlyAndroidTheme {
        OriginalStorageForm(form = form, busy = false, message = null, onChange = {}, onSave = {}, onClose = {})
      }
    }
  }

  @Test
  fun `未設定なら設定する入口だけを出す`() {
    setSummary(OriginalStorageUiState())

    composeTestRule.onNodeWithText("設定する").assertIsDisplayed()
    composeTestRule.onNodeWithText("削除").assertDoesNotExist()
  }

  @Test
  fun `設定済みならバケットと操作を出す`() {
    setSummary(OriginalStorageUiState(savedBucket = "pathly-photos"))

    composeTestRule.onNodeWithText("バケット: pathly-photos").assertIsDisplayed()
    composeTestRule.onNodeWithText("接続を確かめる").assertIsDisplayed()
    composeTestRule.onNodeWithText("変更").assertIsDisplayed()
    composeTestRule.onNodeWithText("削除").assertIsDisplayed()
  }

  @Test
  fun `送信待ちがあれば枚数を出す`() {
    setSummary(OriginalStorageUiState(savedBucket = "pathly-photos", pendingCount = 3))

    composeTestRule.onNodeWithText("原本の送信待ち: 3 枚").assertIsDisplayed()
    composeTestRule.onNodeWithText("モバイル通信でも送る").assertIsDisplayed()
  }

  @Test
  fun `欄が揃うまで保存は押せない`() {
    setForm(StorageForm(endpoint = "https://a.example.com", bucket = "photos", accessKeyId = "id"))

    composeTestRule.onNodeWithText("確かめて保存").assertIsNotEnabled()
  }

  @Test
  fun `保存済みのシークレットがあれば、空のまま保存できる`() {
    setForm(StorageForm(endpoint = "https://a.example.com", bucket = "photos", accessKeyId = "id", hasSavedSecret = true))

    composeTestRule.onNodeWithText("確かめて保存").assertIsEnabled()
    composeTestRule.onNodeWithText("変えないときは空のままにします。").assertIsDisplayed()
  }
}
