package com.drdisagree.teledrive.domain.model

/**
 * ETA of an album, from what is left and how fast the running session is going.
 *
 * A speed of zero means the session has not moved yet, so there is nothing to promise and the answer
 * is null instead of an infinite wait.
 */
fun estimateEtaSeconds(remainingBytes: Long, bytesPerSecond: Long): Long? {
    if (remainingBytes <= 0) return 0
    if (bytesPerSecond <= 0) return null
    return (remainingBytes + bytesPerSecond - 1) / bytesPerSecond
}
