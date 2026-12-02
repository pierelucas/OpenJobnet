package de.pierelucas.openjobnet.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PreviewScreen(path: String?, error: String?, onDismiss: () -> Unit) {
    var pages by remember(path) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var loading by remember(path) { mutableStateOf(path != null) }
    var message by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        if (path == null) {
            loading = false
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) {
            runCatching { renderPages(File(path)) }
        }
        result.onSuccess { pages = it }
            .onFailure {
                message = it.message ?: "PDF nicht lesbar"
                pages = emptyList()
            }
        loading = false
    }

    if (error != null) {
        MessageBanner(error, isError = true, onDismiss = onDismiss)
    }

    when {
        loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            CircularProgressIndicator(Modifier.padding(24.dp))
            Text("PDF wird erzeugt…", Modifier.padding(horizontal = 24.dp))
        }
        message != null -> EmptyState(Icons.Default.List, "Vorschau fehlgeschlagen", message!!)
        pages.isEmpty() -> EmptyState(Icons.Default.List, "Keine Vorschau", "Erzeuge zuerst ein Anschreiben.")
        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages.size) { index ->
                Image(
                    bitmap = pages[index].asImageBitmap(),
                    contentDescription = "Seite ${index + 1}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                )
            }
        }
    }
}

private fun renderPages(file: File): List<Bitmap> {
    val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    return try {
        val result = mutableListOf<Bitmap>()
        for (index in 0 until renderer.pageCount) {
            renderer.openPage(index).use { page ->
                val scale = 2
                val bitmap = Bitmap.createBitmap(
                    page.width * scale,
                    page.height * scale,
                    Bitmap.Config.ARGB_8888,
                )
                bitmap.eraseColor(Color.WHITE)
                val matrix = android.graphics.Matrix().apply { setScale(scale.toFloat(), scale.toFloat()) }
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                result += bitmap
            }
        }
        result
    } finally {
        renderer.close()
        pfd.close()
    }
}
