package jp.essential.app.feature.fastedit

import android.content.Context
import android.net.Uri
import java.io.File
import jp.essential.app.feature.files.*

internal object FilmEditFixture {
    fun video(context: Context): Pair<File, ReferencedFile> {
        val source = File(context.cacheDir, "film-edit-test-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "testsrc2=s=320x180:r=24", "-f", "lavfi", "-i", "sine=frequency=440", "-t", "3", "-c:v", "mpeg4", "-c:a", "aac", "-y", source.absolutePath))
        return source to ReferencedFile(Uri.fromFile(source), source.name, "video/mp4", ReferencedMediaType.Video, source.length(), 3000, 24f, 320, 180)
    }
}
