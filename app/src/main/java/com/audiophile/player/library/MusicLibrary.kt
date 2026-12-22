package com.audiophile.player.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

data class AudioTrackItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val folderPath: String,
    val folderName: String,
    val extension: String,
    val sizeBytes: Long
)

data class MusicFolder(
    val path: String,
    val name: String,
    val tracks: List<AudioTrackItem>
)

object MusicLibrary {

    fun scanLibrary(context: Context): List<MusicFolder> {
        val tracks = mutableListOf<AudioTrackItem>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.IS_MUSIC
        )

        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        try {
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.Audio.Media.DURATION} > 1000",
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val filePath = cursor.getString(dataCol).orEmpty()
                    val file = File(filePath)
                    val ext = file.extension.uppercase().ifEmpty { "AUDIO" }
                    val parentFile = file.parentFile
                    val folderPath = parentFile?.absolutePath ?: "/storage"
                    val folderName = parentFile?.name ?: "Music"

                    val rawTitle = cursor.getString(titleCol).orEmpty()
                    val title = if (rawTitle.isBlank()) file.nameWithoutExtension else rawTitle
                    val rawArtist = cursor.getString(artistCol).orEmpty()
                    val artist = if (rawArtist.isBlank() || rawArtist == "<unknown>") "Unknown Artist" else rawArtist
                    val album = cursor.getString(albumCol).orEmpty().ifBlank { folderName }

                    tracks.add(
                        AudioTrackItem(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id),
                            title = title,
                            artist = artist,
                            album = album,
                            durationMs = cursor.getLong(durCol),
                            folderPath = folderPath,
                            folderName = folderName,
                            extension = ext,
                            sizeBytes = cursor.getLong(sizeCol)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }

        if (tracks.isEmpty()) return emptyList()

        val grouped = tracks.groupBy { it.folderPath }
            .map { (path, list) ->
                MusicFolder(
                    path = path,
                    name = list.first().folderName,
                    tracks = list.sortedBy { it.title.lowercase() }
                )
            }
            .sortedBy { it.name.lowercase() }

        return listOf(
            MusicFolder(
                path = "ALL",
                name = "All Tracks",
                tracks = tracks
            )
        ) + grouped
    }
}
