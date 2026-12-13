package com.tgwrist.app.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.tgwrist.app.R
import com.tgwrist.app.runtime.Config
import com.tgwrist.app.ui.PasscodeLockScreen
import com.tgwrist.app.ui.PasscodeMode

@Composable
fun PasscodeSettingsScreen() {
    val context = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val overscroll = rememberOverscrollEffect()
    val transformationSpec = rememberTransformationSpec()

    val isEnabled by Config.isPasscodeLockEnabledFlow.collectAsState()
    val lockOnScreenOff by Config.passcodeLockOnScreenOffFlow.collectAsState()
    val autoLockMinutes by Config.passcodeAutoLockMinutesFlow.collectAsState()

    var activePasscodeMode by remember { mutableStateOf<PasscodeMode?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        ScreenScaffold(
            scrollState = listState,
            overscrollEffect = overscroll,
            modifier = Modifier.fillMaxSize(),
        ) { contentPadding ->
            TransformingLazyColumn(
                state = listState,
                overscrollEffect = overscroll,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item(key = "title") {
                    ListHeader {
                        Text(
                            text = stringResource(R.string.passcode_lock),
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center,
                            color = Color.White,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // 密码锁总开关
                item(key = "toggle_passcode") {
                    SwitchButton(
                        checked = isEnabled,
                        onCheckedChange = { targetEnabled ->
                            if (targetEnabled) {
                                activePasscodeMode = PasscodeMode.SETUP
                            } else {
                                activePasscodeMode = PasscodeMode.DISABLE
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                            )
                        },
                        label = {
                            Text(stringResource(R.string.passcode_lock_enable))
                        },
                        secondaryLabel = {
                            Text(stringResource(R.string.passcode_lock_desc))
                        },
                        transformation = SurfaceTransformation(transformationSpec),
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                    )
                }

                if (isEnabled) {
                    // 息屏自动上锁开关
                    item(key = "toggle_screen_off") {
                        SwitchButton(
                            checked = lockOnScreenOff,
                            onCheckedChange = { enabled ->
                                Config.passcodeLockOnScreenOff = enabled
                            },
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.ScreenLockPortrait,
                                    contentDescription = null,
                                )
                            },
                            label = {
                                Text(stringResource(R.string.passcode_lock_on_screen_off))
                            },
                            transformation = SurfaceTransformation(transformationSpec),
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                        )
                    }

                    // 修改密码
                    item(key = "change_passcode") {
                        FilledTonalButton(
                            onClick = { activePasscodeMode = PasscodeMode.CHANGE },
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.Password,
                                    contentDescription = null,
                                )
                            },
                            transformation = SurfaceTransformation(transformationSpec),
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                        ) {
                            Text(stringResource(R.string.passcode_change))
                        }
                    }

                    // 立即锁定
                    item(key = "lock_now") {
                        FilledTonalButton(
                            onClick = { Config.lockAppIfEnabled() },
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                )
                            },
                            transformation = SurfaceTransformation(transformationSpec),
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                        ) {
                            Text(stringResource(R.string.passcode_lock_now))
                        }
                    }

                    // 后台自动上锁时间标题
                    item(key = "auto_lock_header") {
                        Text(
                            text = stringResource(R.string.passcode_auto_lock_title),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = Color.Gray,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val timeoutOptions = listOf(
                        1 to R.string.passcode_timeout_1m,
                        3 to R.string.passcode_timeout_3m,
                        10 to R.string.passcode_timeout_10m,
                    )
                    items(timeoutOptions.size, key = { idx -> "timeout_${timeoutOptions[idx].first}" }) { idx ->
                        val (minutes, labelRes) = timeoutOptions[idx]
                        RadioButton(
                            selected = autoLockMinutes == minutes,
                            onSelect = { Config.passcodeAutoLockMinutes = minutes },
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.Timer,
                                    contentDescription = null,
                                )
                            },
                            transformation = SurfaceTransformation(transformationSpec),
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                        ) {
                            Text(stringResource(labelRes))
                        }
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }

        // 设置/修改/关闭密码的全屏 Wear Material 3 数字键盘层
        activePasscodeMode?.let { mode ->
            PasscodeLockScreen(
                mode = mode,
                onSuccess = {
                    val toastRes = when (mode) {
                        PasscodeMode.SETUP -> R.string.passcode_enabled_toast
                        PasscodeMode.CHANGE -> R.string.passcode_changed_toast
                        PasscodeMode.DISABLE -> R.string.passcode_disabled_toast
                        PasscodeMode.UNLOCK -> 0
                    }
                    if (toastRes != 0) {
                        Toast.makeText(context, context.getString(toastRes), Toast.LENGTH_SHORT).show()
                    }
                    activePasscodeMode = null
                },
                onCancel = {
                    activePasscodeMode = null
                },
            )
        }
    }
}
