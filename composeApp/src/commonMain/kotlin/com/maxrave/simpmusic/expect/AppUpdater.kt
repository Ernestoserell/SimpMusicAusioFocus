package com.maxrave.simpmusic.expect

expect fun supportsInAppApkUpdate(): Boolean

expect suspend fun downloadAndInstallApk(
    url: String,
    versionTag: String,
    onProgress: (Float?) -> Unit,
): Result<Unit>
