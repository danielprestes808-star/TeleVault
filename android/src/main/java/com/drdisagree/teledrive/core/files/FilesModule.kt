package com.drdisagree.teledrive.core.files

import com.drdisagree.teledrive.core.media.MediaAlbumSource
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.core.module.dsl.singleOf

val filesModule = module {
    singleOf(::AndroidStoragePaths) bind AppStoragePaths::class
    singleOf(::MediaStoreDownloadWriter) bind DownloadWriter::class
    singleOf(::AndroidFileImporter) bind FileImporter::class
    singleOf(::MediaStoreLocalCopyDeleter) bind LocalCopyDeleter::class
    singleOf(::AndroidPendingShare) bind PendingShare::class
}

/**
 * Registered after the shared modules so these replace the desktop defaults: Koin resolves the last
 * definition of a type.
 */
val mediaBackupModule = module {
    single { com.drdisagree.teledrive.domain.model.DriveOrigin.MOBILE }
    single<MediaAlbumSource> { MediaStoreAlbumSource(get()) }
    single<LocalFileAccess> { ContentUriLocalFileAccess(get(), get()) }
}
