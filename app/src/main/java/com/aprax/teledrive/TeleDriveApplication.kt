package com.aprax.teledrive

import android.app.Application

/**
 * Process-wide entry point referenced by `android:name=".TeleDriveApplication"`
 * in AndroidManifest.xml.
 *
 * Kept intentionally minimal: process-wide wiring (WorkManager configuration,
 * session bootstrap, analytics-free crash handling) belongs here as those
 * features land.
 */
class TeleDriveApplication : Application()
