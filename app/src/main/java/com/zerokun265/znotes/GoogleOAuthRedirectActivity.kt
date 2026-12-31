package com.zerokun265.znotes

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Translucent OAuth 2.0 custom-URI-scheme redirect receiver for Google Drive sign-in.
 * Delivers the authorization callback URI to [GoogleDriveAuthClient] and finishes immediately
 * so Android returns cleanly to the calling activity (FirstSetupActivity or SettingsActivity).
 */
class GoogleOAuthRedirectActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GoogleDriveAuthClient.handleRedirectUri(intent?.data)
        finish()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        GoogleDriveAuthClient.handleRedirectUri(intent?.data)
        finish()
    }
}
