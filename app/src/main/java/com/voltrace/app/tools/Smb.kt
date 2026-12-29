package com.voltrace.app.tools

import com.voltrace.app.data.SmbProfile
import jcifs.CIFSContext
import jcifs.SmbConstants
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbFile
import java.io.InputStream
import java.io.OutputStream
import java.net.UnknownHostException
import java.util.Properties

/** One row of a folder listing. */
class SmbEntry(
    val name: String,
    val isFolder: Boolean,
    val isShare: Boolean,
    val size: Long,
    val modifiedMs: Long,
    val file: SmbFile,
)

/**
 * A connection to one SMB/CIFS file server (Windows sharing, NAS boxes, Samba).
 * All methods do network I/O: call them off the main thread.
 */
class SmbSession(val profile: SmbProfile, password: String) {
    private val context: CIFSContext
    val root: SmbFile

    init {
        val props = Properties()
        props.setProperty("jcifs.smb.client.minVersion", if (profile.allowSmb1) "SMB1" else "SMB202")
        props.setProperty("jcifs.smb.client.maxVersion", "SMB311")
        props.setProperty("jcifs.resolveOrder", "DNS")
        props.setProperty("jcifs.smb.client.connTimeout", "8000")
        props.setProperty("jcifs.smb.client.responseTimeout", "20000")
        props.setProperty("jcifs.smb.client.soTimeout", "30000")
        // Guest sessions cannot sign, so signing is only insisted on for real accounts.
        props.setProperty("jcifs.smb.client.ipcSigningEnforced", if (profile.user.isBlank()) "false" else "true")
        val base = BaseContext(PropertyConfiguration(props))
        context = if (profile.user.isBlank()) {
            base.withGuestCrendentials()
        } else {
            base.withCredentials(NtlmPasswordAuthenticator(profile.domain.ifBlank { null }, profile.user, password))
        }
        val server = SmbFile("smb://${profile.host}/", context)
        root = if (profile.share.isBlank()) server else SmbFile(server, profile.share.trim('/') + "/")
    }

    /** Shares when [folder] is the server itself, otherwise files and folders. Folders first. */
    fun list(folder: SmbFile): List<SmbEntry> {
        val out = ArrayList<SmbEntry>()
        for (f in folder.listFiles()) {
            val share = f.type == SmbConstants.TYPE_SHARE
            // Printers and named pipes also show up at server level; only disk shares are useful here.
            if (!share && f.type != SmbConstants.TYPE_FILESYSTEM) continue
            val isFolder = share || f.isDirectory
            out.add(
                SmbEntry(
                    name = f.name.trimEnd('/'),
                    isFolder = isFolder,
                    isShare = share,
                    size = if (isFolder) 0 else f.length(),
                    modifiedMs = if (share) 0 else f.lastModified(),
                    file = f,
                )
            )
        }
        return out.sortedWith(compareByDescending<SmbEntry> { it.isFolder }.thenBy { it.name.lowercase() })
    }

    fun read(file: SmbFile): InputStream = file.openInputStream()

    fun write(folder: SmbFile, name: String): OutputStream = SmbFile(folder, name).openOutputStream()

    fun makeFolder(folder: SmbFile, name: String) {
        SmbFile(folder, name.trim('/') + "/").mkdir()
    }

    /** Deletes a file, or a folder together with everything inside it. */
    fun delete(file: SmbFile) {
        file.delete()
    }

    fun close() {
        try {
            context.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        /** A short explanation of a failure, in terms the user can act on. */
        fun explain(e: Throwable): String {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is SmbAuthException) return "The server refused the user name or password."
                if (cause is UnknownHostException) return "The server name could not be found."
                if (cause is java.net.ConnectException || cause is java.net.SocketTimeoutException || cause is java.net.NoRouteToHostException) {
                    return "The server did not answer. Check the address and that this phone is on the same network."
                }
                cause = cause.cause
            }
            val message = e.message.orEmpty()
            return when {
                "not supported" in message.lowercase() || "dialect" in message.lowercase() ->
                    "The server only speaks an old SMB version. Turn on \"Allow old SMB1 servers\" in this profile."
                "access is denied" in message.lowercase() -> "Access denied for this account."
                message.isNotBlank() -> message
                else -> "The operation failed."
            }
        }
    }
}
