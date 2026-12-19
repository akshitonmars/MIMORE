package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.MimoreErrorBanner
import com.mimore.app.ui.components.MimoreGoogleGIcon
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.AuthUiState

enum class AuthMode { SIGN_IN, SIGN_UP, RECOVER }

@Composable
fun AuthScreen(
    preferences: AppPreferencesState,
    authState: AuthUiState,
    onSignIn: (email: String, password: String) -> Unit,
    onSignUp: (email: String, password: String, displayName: String) -> Unit,
    onRecoverPassword: (email: String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onContinueLocal: (() -> Unit)? = null,
    onClearMessages: () -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    var mode by remember { mutableStateOf(AuthMode.SIGN_IN) }
    var email by remember { mutableStateOf(preferences.profileEmail) }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf(preferences.profileDisplayName) }
    var revealPassword by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background),
    ) {
        MimorePaperBackdrop(animated = false, modifier = Modifier.height(0.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            MimoreSubpageHeader(
                title = when (mode) {
                    AuthMode.SIGN_IN -> "Sign in"
                    AuthMode.SIGN_UP -> "Create account"
                    AuthMode.RECOVER -> "Reset password"
                },
                onBack = onBack,
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AuthFormContent(
                    preferences = preferences,
                    authState = authState,
                    mode = mode,
                    email = email,
                    password = password,
                    displayName = displayName,
                    revealPassword = revealPassword,
                    onModeChange = {
                        onClearMessages()
                        mode = it
                    },
                    onEmailChange = { email = it },
                    onPasswordChange = { password = it },
                    onDisplayNameChange = { displayName = it },
                    onToggleReveal = { revealPassword = !revealPassword },
                    onSignIn = { onSignIn(email, password) },
                    onSignUp = { onSignUp(email, password, displayName) },
                    onRecoverPassword = { onRecoverPassword(email) },
                    onGoogleSignIn = onGoogleSignIn,
                    onContinueLocal = onContinueLocal,
                )
            }
        }
    }
}

@Composable
fun AuthFormContent(
    preferences: AppPreferencesState,
    authState: AuthUiState,
    mode: AuthMode,
    email: String,
    password: String,
    displayName: String,
    revealPassword: Boolean,
    onModeChange: (AuthMode) -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onToggleReveal: () -> Unit,
    onSignIn: () -> Unit,
    onSignUp: () -> Unit,
    onRecoverPassword: () -> Unit,
    onGoogleSignIn: () -> Unit,
    onContinueLocal: (() -> Unit)? = null,
) {
    val p = MimoreTheme.palette
    val configured = preferences.hasNeonAuthConfig

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = when (mode) {
                AuthMode.SIGN_IN -> "Welcome back"
                AuthMode.SIGN_UP -> "Create your account"
                AuthMode.RECOVER -> "Reset password"
            },
            style = MaterialTheme.typography.headlineLarge,
            color = p.primaryText,
        )
        Text(
            text = when (mode) {
                AuthMode.SIGN_IN -> "Sync your profile, usage, and waitlist spot."
                AuthMode.SIGN_UP -> "Starts on the Free plan automatically."
                AuthMode.RECOVER -> "We'll send a reset link to your email."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
        )
    }

    if (!configured) {
        Surface(
            color = p.warningSubtle,
            shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Sign-in isn't configured in this build",
                    style = MaterialTheme.typography.labelLarge,
                    color = p.primaryText,
                )
                Text(
                    text = "Set your project URL and anon key in Settings → App → Account backend to enable email and Google sign-in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
            }
        }
    }

    AnimatedVisibility(visible = !authState.errorMessage.isNullOrBlank()) {
        MimoreErrorBanner(message = authState.errorMessage.orEmpty())
    }

    AnimatedVisibility(visible = !authState.infoMessage.isNullOrBlank()) {
        Surface(
            color = p.successSubtle,
            shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = authState.infoMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = p.primaryText,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }
    }

    if (mode != AuthMode.RECOVER) {
        Surface(
            color = p.surface,
            shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
            border = BorderStroke(0.8.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(enabled = !authState.loading, onClick = onGoogleSignIn),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MimoreGoogleGIcon(size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Continue with Google",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = p.primaryText,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HorizontalDivider(modifier = Modifier.weight(1f), thickness = 0.6.dp, color = p.hairline)
            Text("or", style = MaterialTheme.typography.labelSmall, color = p.mutedText)
            HorizontalDivider(modifier = Modifier.weight(1f), thickness = 0.6.dp, color = p.hairline)
        }
    }

    if (mode == AuthMode.SIGN_UP) {
        MimoreTextField(
            value = displayName,
            onValueChange = onDisplayNameChange,
            label = "Display name",
            placeholder = "Your name",
        )
    }

    MimoreTextField(
        value = email,
        onValueChange = onEmailChange,
        label = "Email",
        placeholder = "you@example.com",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )

    if (mode != AuthMode.RECOVER) {
        MimoreTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = "Password",
            placeholder = "At least 6 characters",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailing = {
                Text(
                    text = if (revealPassword) "Hide" else "Show",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable(onClick = onToggleReveal)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            },
        )
    }

    MimorePrimaryButton(
        text = when (mode) {
            AuthMode.SIGN_IN -> "Sign in"
            AuthMode.SIGN_UP -> "Create account"
            AuthMode.RECOVER -> "Send reset link"
        },
        loading = authState.loading,
        enabled = email.isNotBlank() && (mode == AuthMode.RECOVER || password.length >= 6),
        onClick = {
            when (mode) {
                AuthMode.SIGN_IN -> onSignIn()
                AuthMode.SIGN_UP -> onSignUp()
                AuthMode.RECOVER -> onRecoverPassword()
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (mode) {
            AuthMode.SIGN_IN -> {
                Text(
                    text = "Forgot password?",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                    modifier = Modifier
                        .clickable { onModeChange(AuthMode.RECOVER) }
                        .padding(vertical = 4.dp),
                )
                Text(
                    text = "Create account",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable { onModeChange(AuthMode.SIGN_UP) }
                        .padding(vertical = 4.dp),
                )
            }
            AuthMode.SIGN_UP -> {
                Text(
                    text = "Already have an account?",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                )
                Text(
                    text = "Sign in",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable { onModeChange(AuthMode.SIGN_IN) }
                        .padding(vertical = 4.dp),
                )
            }
            AuthMode.RECOVER -> {
                Text(
                    text = "Back to sign in",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable { onModeChange(AuthMode.SIGN_IN) }
                        .padding(vertical = 4.dp),
                )
            }
        }
    }

    if (onContinueLocal != null) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Continue without an account",
            style = MaterialTheme.typography.bodySmall,
            color = p.mutedText,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onContinueLocal)
                .padding(vertical = 10.dp),
        )
    }
}
