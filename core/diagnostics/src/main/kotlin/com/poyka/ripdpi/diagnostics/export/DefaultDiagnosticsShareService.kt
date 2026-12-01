package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactQueryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactReadStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.diagnostics.DiagnosticsShareService
import com.poyka.ripdpi.diagnostics.export.runtime.currentXrayExportContext
import com.poyka.ripdpi.diagnostics.model.ShareSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class DefaultDiagnosticsShareService
    @Inject
    constructor(
        private val scanRecordStore: DiagnosticsScanRecordStore,
        private val artifactReadStore: DiagnosticsArtifactReadStore,
        private val artifactQueryStore: DiagnosticsArtifactQueryStore,
        private val archiveExporter: DiagnosticsArchiveExporter,
        @param:Named("diagnosticsJson")
        private val json: Json,
        private val serviceStateStore: ServiceStateStore,
    ) : DiagnosticsShareService {
        override suspend fun buildShareSummary(sessionId: String?): ShareSummary =
            withContext(Dispatchers.IO) {
                val summary =
                    DiagnosticsShareSummaryBuilder.build(
                        sessionId = sessionId,
                        scanRecordStore = scanRecordStore,
                        artifactReadStore = artifactReadStore,
                        artifactQueryStore = artifactQueryStore,
                        json = json,
                    )
                val providerContext = serviceStateStore.currentXrayExportContext()
                if (providerContext == null) summary else summary.copy(body = "${summary.body}\n\n$providerContext")
            }

        override suspend fun createArchive(
            request: DiagnosticsArchiveRequest,
        ): com.poyka.ripdpi.diagnostics.model.DiagnosticsArchive =
            withContext(Dispatchers.IO) { archiveExporter.createArchive(request) }

        override suspend fun writeArchive(
            request: DiagnosticsArchiveRequest,
            destination: OutputStream,
        ) = withContext(Dispatchers.IO) { archiveExporter.writeArchive(request, destination) }
    }
