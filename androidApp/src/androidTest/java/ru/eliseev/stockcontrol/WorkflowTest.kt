package ru.eliseev.stockcontrol

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run against a fresh :server:localDemo instance. */
@RunWith(AndroidJUnit4::class)
class WorkflowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun waitText(text: String) {
        ui.waitUntil(60000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(text: String) {
        waitText(text)
        ui.waitUntil(60000) {
            ui.onAllNodesWithText(text).filter(isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onAllNodesWithText(text).filter(hasClickAction()).onLast().performClick()
    }

    private fun dismiss() {
        click("Понятно")
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        val i = InstrumentationRegistry.getInstrumentation()
        val f = File(i.targetContext.getExternalFilesDir("verification"), "$name.png")
        f.outputStream().use {
            i.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun draft(type: String, q: String) {
        click("Документы")
        click(if (type == "RECEIPT") "+ Приход" else "− Расход")
        click("Создать черновик")
        waitText("Добавить товар")
        click("Добавить товар")
        click("Болт М8×30")
        ui.onNodeWithText("Количество, шт.").performTextReplacement(q)
        click("Сохранить")
        waitText("Количество сохранено")
        dismiss()
        ui.onNodeWithText("Провести документ").performScrollTo().performClick()
        click("Подтвердить")
    }

    @Test
    fun receiptIssueConflictOfflineAndLogout() {
        waitText("Логин")
        shot("01-login")
        ui.onNodeWithText("Логин").performTextInput("eliseev")
        ui.onNodeWithText("Пароль").performTextInput("EliseevDemo2026!")
        ui.onNodeWithText("Войти").performScrollTo()
        click("Войти")
        waitText("Болт М8×30")
        ui.onNodeWithText("120 шт.").assertExists()
        shot("02-catalog")
        draft("RECEIPT", "50")
        waitText("Документ проведён")
        dismiss()
        shot("03-receipt")
        ui.onNodeWithContentDescription("Назад").performClick()
        click("Запасы")
        ui.onNodeWithContentDescription("Обновить").performClick()
        waitText("170 шт.")
        draft("ISSUE", "30")
        waitText("Документ проведён")
        dismiss()
        ui.onNodeWithContentDescription("Назад").performClick()
        click("Запасы")
        ui.onNodeWithContentDescription("Обновить").performClick()
        waitText("140 шт.")
        shot("04-balance")
        draft("ISSUE", "200")
        waitText("Болт М8×30: доступно 140 шт.")
        shot("05-insufficient")
        dismiss()
        ui.onNodeWithText("Провести документ").assertExists()
        ui.onNodeWithContentDescription("Назад").performClick()
        click("Профиль")
        shot("06-profile")
        ui.onNodeWithText("Тёмная тема").performScrollTo().performClick()
        ui.onNodeWithText("Офлайн-просмотр").performScrollTo()
        ui.onNode(isToggleable()).performClick()
        click("Запасы")
        waitText("140 шт.")
        ui.onNodeWithText("Офлайн · только просмотр", substring = true).assertExists()
        shot("07-offline-dark")
        click("Болт М8×30")
        ui.onNodeWithText("Оформить расход").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Назад").performClick()
        click("Профиль")
        ui.onNodeWithText("Выйти из аккаунта").performScrollTo().performClick()
        click("Подтвердить")
        waitText("Логин")
    }
}
