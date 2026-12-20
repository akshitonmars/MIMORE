# Android Authentication

Mimore requires an account before the main app can be opened. First-run onboarding and the returning-user sign-in gate both use the same Neon Auth account session.

## Google sign-in

The Android app uses Android Credential Manager with the Google ID SDK. The selected account's ID token is exchanged directly with Neon Auth through the Better Auth social sign-in endpoint.

The app build needs the Google **Web application client ID** as `GOOGLE_WEB_CLIENT_ID` or the Gradle property `google.web.client.id`. The Android OAuth client in Google Cloud must also match the app's package name (`com.mimore.app`) and the signing certificate SHA-1 used for the installed build.

Keep the Google Web client secret in Neon Auth's provider configuration. Never place that secret in Android resources, Gradle build configuration, or the APK.

## Email authentication

Users can create an account, sign in with email and password, or request a password reset from the same authentication screen. New account passwords must contain at least eight characters.

## Session requirement

The main application is shown only after Neon Auth returns a valid account session. Signing out returns the user to the sign-in screen; there is no guest or local-only entry path.
