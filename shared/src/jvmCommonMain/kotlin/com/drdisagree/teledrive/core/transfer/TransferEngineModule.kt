package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.files.LocalFileAccess
import com.drdisagree.teledrive.core.files.PlainLocalFileAccess
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.bind
import org.koin.dsl.module

val transferEngineModule = module {
    singleOf(::ApkIconUploader)
    singleOf(::PartUploader)
    singleOf(::PartDownloader)
    single { UploadVerifier(get(), get(), get()) }
    singleOf(::DamagedUploads)
    single { PlainLocalFileAccess } bind LocalFileAccess::class
    singleOf(::TransferExecutor)
    singleOf(::TransferQueueDrainer)
}
