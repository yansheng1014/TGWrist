package com.tgwrist.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.tgwrist.app.R
import com.tgwrist.app.runtime.Config
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class PasscodeMode {
    UNLOCK,
    SETUP,
    CHANGE,
    DISABLE,
}

private enum class PasscodeStep {
    VERIFY_CURRENT,
    ENTER_NEW,
    CONFIRM_NEW,
}

private const val PASSCODE_LENGTH = 4

/**
 * 标准 Wear Compose Material 3 四位数字密码锁界面。
 * 适配圆形表盘内切安全区，支持解锁、首次设置、修改密码与关闭前验证。
 */
@Composable
fun PasscodeLockScreen(
    mode: PasscodeMode,
    onSuccess: () -> Unit,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var step by remember(mode) {
        mutableStateOf(
            when (mode) {
                PasscodeMode.UNLOCK, PasscodeMode.CHANGE, PasscodeMode.DISABLE -> PasscodeStep.VERIFY_CURRENT
                PasscodeMode.SETUP -> PasscodeStep.ENTER_NEW
            }
        )
    }
    var enteredPin by remember(mode) { mutableStateOf("") }
    var firstNewPin by remember(mode) { mutableStateOf("") }
    var errorResId by remember(mode) { mutableIntStateOf(0) }
    val shakeOffset = remember { Animatable(0f) }

    fun triggerError(resId: Int) {
        errorResId = resId
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            shakeOffset.snapTo(0f)
            val offsets = listOf(-12f, 12f, -9f, 9f, -5f, 5f, 0f)
            for (target in offsets) {
                shakeOffset.animateTo(target, animationSpec = tween(durationMillis = 36))
            }
            delay(220L)
            enteredPin = ""
        }
    }

    fun handleCompletePin(pin: String) {
        when (step) {
            PasscodeStep.VERIFY_CURRENT -> {
                if (Config.verifyPasscode(pin)) {
                    errorResId = 0
                    when (mode) {
                        PasscodeMode.UNLOCK -> {
                            Config.unlockApp()
                            onSuccess()
                        }
                        PasscodeMode.DISABLE -> {
                            Config.disableAndClearPasscode()
                            onSuccess()
                        }
                        PasscodeMode.CHANGE -> {
                            enteredPin = ""
                            firstNewPin = ""
                            step = PasscodeStep.ENTER_NEW
                        }
                        PasscodeMode.SETUP -> Unit
                    }
                } else {
                    triggerError(R.string.passcode_wrong)
                }
            }
            PasscodeStep.ENTER_NEW -> {
                errorResId = 0
                firstNewPin = pin
                enteredPin = ""
                step = PasscodeStep.CONFIRM_NEW
            }
            PasscodeStep.CONFIRM_NEW -> {
                if (pin == firstNewPin) {
                    errorResId = 0
                    Config.setPasscode(pin)
                    Config.unlockApp()
                    onSuccess()
                } else {
                    firstNewPin = ""
                    step = PasscodeStep.ENTER_NEW
                    triggerError(R.string.passcode_mismatch)
                }
            }
        }
    }

    fun appendDigit(digit: Char) {
        if (enteredPin.length >= PASSCODE_LENGTH) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        errorResId = 0
        val next = enteredPin + digit
        enteredPin = next
        if (next.length == PASSCODE_LENGTH) {
            handleCompletePin(next)
        }
    }

    fun deleteLastDigit() {
        if (enteredPin.isEmpty()) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        errorResId = 0
        enteredPin = enteredPin.dropLast(1)
    }

    val titleText = when {
        errorResId != 0 -> stringResource(errorResId)
        step == PasscodeStep.VERIFY_CURRENT && mode == PasscodeMode.UNLOCK ->
            stringResource(R.string.passcode_enter_to_unlock)
        step == PasscodeStep.VERIFY_CURRENT ->
            stringResource(R.string.passcode_enter_current)
        step == PasscodeStep.ENTER_NEW ->
            stringResource(R.string.passcode_enter_new)
        else ->
            stringResource(R.string.passcode_confirm_new)
    }

    val containerBg = MaterialTheme.colorScheme.background
    val activeDotColor = if (errorResId != 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val inactiveDotColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    val keyContainerColor = MaterialTheme.colorScheme.surfaceContainer
    val keyContentColor = MaterialTheme.colorScheme.onSurface
    val actionContainerColor = MaterialTheme.colorScheme.surfaceContainerLow

    // 拦截底层点击，防止密码锁遮罩下方的页面被误触
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(containerBg)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = {}
            ),
        contentAlignment = Alignment.Center,
    ) {
        val diameter = minOf(maxWidth, maxHeight)
        // Wear OS 标准 3x4 数字键盘布局（圆润胶囊键，在圆形表盘安全区内最大化触控热区）
        val keyWidth = (diameter * 0.22f).coerceIn(38.dp, 52.dp)
        val keyHeight = (diameter * 0.145f).coerceIn(26.dp, 34.dp)
        val keyGapX = (diameter * 0.025f).coerceIn(4.dp, 7.dp)
        val keyGapY = (diameter * 0.018f).coerceIn(3.dp, 5.dp)
        val topPad = (diameter * 0.055f).coerceIn(8.dp, 14.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPad, bottom = topPad * 0.7f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (mode == PasscodeMode.UNLOCK && errorResId == 0) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (errorResId != 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(modifier = Modifier.height(5.dp))

            // 4 位密码圆点指示器
            Row(
                modifier = Modifier.offset { IntOffset(shakeOffset.value.roundToInt(), 0) },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(PASSCODE_LENGTH) { index ->
                    val filled = index < enteredPin.length
                    Box(
                        modifier = Modifier
                            .size(if (filled) 9.dp else 7.dp)
                            .clip(CircleShape)
                            .background(if (filled) activeDotColor else inactiveDotColor)
                    )
                }
            }

            Spacer(modifier = Modifier.height(7.dp))

            // 标准 3x4 数字键盘：1-2-3 / 4-5-6 / 7-8-9 / ✕-0-⌫
            val digitRows = remember {
                listOf(
                    listOf('1', '2', '3'),
                    listOf('4', '5', '6'),
                    listOf('7', '8', '9'),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(keyGapY),
            ) {
                digitRows.forEach { rowDigits ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(keyGapX),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        rowDigits.forEach { digit ->
                            PasscodeDigitKey(
                                digit = digit,
                                width = keyWidth,
                                height = keyHeight,
                                containerColor = keyContainerColor,
                                contentColor = keyContentColor,
                                onClick = { appendDigit(digit) },
                            )
                        }
                    }
                }

                // 底行：左侧（取消/清空）、中间（0）、右侧（退格）
                Row(
                    horizontalArrangement = Arrangement.spacedBy(keyGapX),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val canCancelOrClear = (onCancel != null && mode != PasscodeMode.UNLOCK) || enteredPin.isNotEmpty()
                    FilledTonalIconButton(
                        onClick = {
                            if (enteredPin.isNotEmpty() && mode == PasscodeMode.UNLOCK) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                enteredPin = ""
                                errorResId = 0
                            } else if (onCancel != null && mode != PasscodeMode.UNLOCK) {
                                onCancel()
                            }
                        },
                        enabled = canCancelOrClear,
                        modifier = Modifier
                            .width(keyWidth)
                            .height(keyHeight),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = actionContainerColor,
                            contentColor = keyContentColor,
                            disabledContainerColor = Color.Transparent,
                            disabledContentColor = keyContentColor.copy(alpha = 0.2f),
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.passcode_cancel),
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    PasscodeDigitKey(
                        digit = '0',
                        width = keyWidth,
                        height = keyHeight,
                        containerColor = keyContainerColor,
                        contentColor = keyContentColor,
                        onClick = { appendDigit('0') },
                    )

                    FilledTonalIconButton(
                        onClick = { deleteLastDigit() },
                        enabled = enteredPin.isNotEmpty(),
                        modifier = Modifier
                            .width(keyWidth)
                            .height(keyHeight),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = actionContainerColor,
                            contentColor = keyContentColor,
                            disabledContainerColor = Color.Transparent,
                            disabledContentColor = keyContentColor.copy(alpha = 0.2f),
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = stringResource(R.string.passcode_delete),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PasscodeDigitKey(
    digit: Char,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier
            .width(width)
            .height(height),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Text(
            text = digit.toString(),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
    }
}
