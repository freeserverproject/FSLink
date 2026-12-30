package jp.aoichaan0513.fslink.api

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.supabase.postgrest.PostgrestClient
import io.supabase.postgrest.builder.PostgrestFilterBuilder
import io.supabase.postgrest.builder.Returning
import io.supabase.postgrest.http.PostgrestHttpException
import jp.aoichaan0513.fslink.consts.AccessLog
import jp.aoichaan0513.fslink.consts.FreeserverUser
import jp.aoichaan0513.fslink.consts.JsonLocation
import java.util.UUID

class PlayerAPI(private val postgrestClient: PostgrestClient?) {
    private val gson = Gson()
    private val client get() = checkNotNull(postgrestClient) { "PostgREST が設定されていません。" }

    private fun users() = client.from<FreeserverUser>(MainAPI.TableName.FREESERVER_USER.table)

    // postgrest-kt 0.2.0 はフィルター生成時に検索パラメータを引き継がないため、列指定は最後に行う。
    private fun PostgrestFilterBuilder<FreeserverUser>.readUsers() =
        select("mcuuid,discord_id").executeAndGetList<FreeserverUser>()

    fun getUsers() = users().select().readUsers()

    fun findByUuid(uuid: UUID) = users().select().eq("mcuuid", uuid).readUsers().singleOrNull()

    fun findByDiscordId(discordId: String) = users().select().eq("discord_id", discordId).readUsers().singleOrNull()

    fun ensureUser(uuid: UUID) {
        try {
            // 既存の連携やログアウト位置を上書きしないよう、初回登録には UUID だけを送る。
            client.from<Map<String, UUID>>(MainAPI.TableName.FREESERVER_USER.table)
                .insert(value = mapOf("mcuuid" to uuid), returning = Returning.MINIMAL)
                .execute()
        } catch (e: PostgrestHttpException) {
            // 再接続や同時登録では一意制約違反が正常に起こる。ほかの競合や通信失敗は呼び出し元に返す。
            if (e.status != 409) throw e
            val code = gson.fromJson(e.data, JsonObject::class.java)?.get("code")?.asString
            if (code != "23505") throw e
        }
    }

    fun recordAccess(log: AccessLog) {
        client.from<AccessLog>(MainAPI.TableName.ACCESS_LOG.table)
            .insert(value = log, returning = Returning.MINIMAL)
            .execute()
    }

    fun saveLogoutLocation(uuid: UUID, location: JsonLocation) {
        users().update(mapOf("last_logout_location" to location))
            .eq("mcuuid", uuid)
            .select("mcuuid")
            .single()
            .execute()
    }

    fun link(uuid: UUID, discordId: String) {
        ensureUser(uuid)
        // コード発行後に別の連携が成立していても上書きしない。更新 0 件でも HTTP は成功し得る。
        val updated = users().update(mapOf("discord_id" to discordId))
            .eq("mcuuid", uuid)
            .`is`("discord_id", null)
            .readUsers().single()
        check(updated == FreeserverUser(uuid, discordId))
    }

    fun unlink(uuid: UUID, discordId: String) {
        // 権限の変更中に連携先が変わっていた場合、別のアカウントの連携を解除してはいけない。
        val updated = users().update(mapOf("discord_id" to null))
            .eq("mcuuid", uuid)
            .eq("discord_id", discordId)
            .readUsers().single()
        check(updated == FreeserverUser(uuid, null))
    }
}
