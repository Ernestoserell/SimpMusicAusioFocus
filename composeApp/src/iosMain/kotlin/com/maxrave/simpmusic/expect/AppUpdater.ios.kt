package com.maxrave.simpmusic.expect

actual fun supportsInAppApkUpdate(): Boolean = false

actual suspend fun downloadAndInstallApk(
    url: String,
    versionTag: String,
    onProgress: (Float?) -> Unit,
): Result<Unit> = Result.failure(UnsupportedOperationException("In-app APK update is Android-only"))
