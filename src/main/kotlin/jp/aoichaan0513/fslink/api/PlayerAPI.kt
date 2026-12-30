package jp.aoichaan0513.fslink.api

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.supabase.postgrest.PostgrestClient
import io.supabase.postgrest.builder.Count
import io.supabase.postgrest.builder.PostgrestTransformBuilder
import io.supabase.postgrest.builder.Returning
import io.supabase.postgrest.http.PostgrestHttpException
import jp.aoichaan0513.fslink.consts.AccessLog
import jp.aoichaan0513.fslink.consts.FreeserverUser
import jp.aoichaan0513.fslink.consts.JsonLocation
import java.util.UUID

class DuplicateUserException(val column: String) : IllegalStateException()

class PlayerAPI(private val postgrestClient: PostgrestClient?) {
    private val gson = Gson()
    private val client get() = checkNotNull(postgrestClient) { "PostgREST が設定されていません。" }
    private val userColumns = "mcuuid,discord_id"

    private fun users() = client.from<FreeserverUser>(MainAPI.TableName.FREESERVER_USER.table)

    fun getUsers(): List<FreeserverUser> {
        val result = mutableListOf<FreeserverUser>()
        val discordIds = mutableSetOf<String>()
        val pageSize = 1000L
        while (true) {
            // DB の取得上限が指定件数より小さくても途中で打ち切らないよう、実際に読めた件数で進める。
            val offset = result.size.toLong()
            val page = users().select()
                .order("mcuuid")
                .range(offset, offset + pageSize - 1)
                .select(userColumns)
                .executeAndGetList<FreeserverUser>()
            if (page.isEmpty()) return result

            // ページ境界の重複も権限変更を始める前に検出する。UUID は昇順なので直前の行と比較できる。
            for (user in page) {
                if (result.lastOrNull()?.mcuuid == user.mcuuid) throw DuplicateUserException("mcuuid")
                if (user.discord_id != null && !discordIds.add(user.discord_id)) {
                    throw DuplicateUserException("discord_id")
                }
                result.add(user)
            }
        }
    }

    private fun PostgrestTransformBuilder<FreeserverUser>.readUser(column: String): FreeserverUser? {
        // postgrest-kt 0.2.0 はフィルター生成時に検索パラメータを引き継がないため、列指定は最後に行う。
        val response = select(userColumns).execute()
        val rows = jsonConverter.deserializeList(checkNotNull(response.body), FreeserverUser::class.java)
        if (rows.size > 1 || (response.count ?: 0L) > 1) throw DuplicateUserException(column)
        return rows.firstOrNull()
    }

    // 取得上限が 1 件でも、絞り込み後の総件数から重複を検出できるようにする。
    private fun findUser(column: String, value: Any) =
        users().select(count = Count.EXACT).eq(column, value).limit(2).readUser(column)

    fun findByUuid(uuid: UUID) = findUser("mcuuid", uuid)

    fun findByDiscordId(discordId: String) = findUser("discord_id", discordId)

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
            .readUser("mcuuid")
        check(updated == FreeserverUser(uuid, discordId))
    }

    fun unlink(uuid: UUID, discordId: String) {
        // 権限の変更中に連携先が変わっていた場合、別のアカウントの連携を解除してはいけない。
        val updated = users().update(mapOf("discord_id" to null))
            .eq("mcuuid", uuid)
            .eq("discord_id", discordId)
            .readUser("mcuuid")
        check(updated == FreeserverUser(uuid, null))
    }
}
