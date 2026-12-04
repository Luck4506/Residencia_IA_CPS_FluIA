package com.fluia.fluiagent.profile

import android.content.Context
import android.util.AtomicFile
import java.io.File

/** Porta de persistência; uma implementação remota poderá ser criada posteriormente. */
interface UserProfileRepository {
    fun read(): UserProfile?
    fun save(profile: UserProfile)
    fun delete()
}

/** Executar em IO. Arquivo privado, fora de backup, sem sincronização com Firebase. */
class LocalProfileRepository(context: Context, scope: String) : UserProfileRepository {
    private val file = AtomicFile(File(context.noBackupFilesDir, "profiles/${profileStorageKey(scope)}.json"))
    override fun read(): UserProfile? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return file.openRead().use { ProfileJson.decode(it.readBytes().toString(Charsets.UTF_8)) }
    }
    override fun save(profile: UserProfile) {
        check(file.baseFile.parentFile!!.isDirectory || file.baseFile.parentFile!!.mkdirs())
        val output = file.startWrite()
        try {
            output.write(ProfileJson.encode(profile).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }
    override fun delete() {
        file.delete()
        check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists())
    }
}
