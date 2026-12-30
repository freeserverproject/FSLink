package jp.aoichaan0513.fslink.api

import io.supabase.postgrest.PostgrestClient
import io.supabase.postgrest.http.PostgrestHttpClientApache
import io.supabase.postgrest.http.PostgrestHttpException
import io.supabase.postgrest.jsonConverter
import jp.aoichaan0513.fslink.Main
import org.apache.hc.client5.http.config.RequestConfig
import org.apache.hc.client5.http.impl.classic.HttpClients
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.GameMode
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import java.net.URI
import java.net.URISyntaxException
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.function.Supplier

class MainAPI {
    companion object {

        private val hidePlayers = mutableSetOf<UUID>()

        val mainExecutor = Executor { Bukkit.getScheduler().runTask(Main.pluginInstance, it) }
        val asyncExecutor = Executor { Bukkit.getScheduler().runTaskAsynchronously(Main.pluginInstance, it) }

        fun <T> runAsync(task: () -> T): CompletableFuture<T> =
            CompletableFuture.supplyAsync(Supplier { task() }, asyncExecutor)

        fun logFailure(operation: String, error: Throwable) {
            // 例外文やレスポンス本文には接続情報や IP アドレスが含まれることがある。
            val cause = if (error is CompletionException) error.cause ?: error else error
            val reason = when (cause) {
                is PostgrestHttpException -> "HTTP ${cause.status}"
                is DuplicateUserException -> "データ不整合: freeserver_user の ${cause.column} が重複しています"
                else -> cause.javaClass.simpleName
            }
            Main.pluginInstance.logger.warning("$operation ($reason)")
        }

        fun addHidePlayer(p: Player, force: Boolean = true) {
            hidePlayers.add(p.uniqueId)

            if (force)
                for (player: Player in Bukkit.getOnlinePlayers())
                    hidePlayers(player)
        }

        fun removeHidePlayer(p: Player, force: Boolean = true) {
            hidePlayers.remove(p.uniqueId)
            if (force)
                for (player: Player in Bukkit.getOnlinePlayers())
                    hidePlayers(player, true)
        }

        fun hidePlayers(p: Player, isRefresh: Boolean = false) {
            if (isRefresh)
                for (player: Player in Bukkit.getOnlinePlayers()
                    .filter { player -> !hidePlayers.contains(player.uniqueId) })
                    p.showPlayer(player)
            for (uuid in hidePlayers.filter { isPlayerOnline(it) }.toSet())
                p.hidePlayer(Bukkit.getPlayer(uuid)!!)
        }

        // プレイヤーがオンラインか
        fun isPlayerOnline(name: String): Boolean {
            return isPlayerOnline(Bukkit.getOfflinePlayer(name))
        }

        fun isPlayerOnline(uuid: UUID): Boolean {
            return isPlayerOnline(Bukkit.getOfflinePlayer(uuid))
        }

        fun isPlayerOnline(p: Player): Boolean {
            return p.isOnline
        }

        fun isPlayerOnline(p: OfflinePlayer): Boolean {
            return p.isOnline
        }

        // プレイヤーが権限を所持しているか
        fun isAdmin(p: Player): Boolean {
            return p.isOp
        }

        // プレフィックス
        fun getPrefix(prefixType: PrefixType): String {
            return getPrefix(prefixType.backColor, prefixType.forwardColor)
        }

        fun getPrefix(backColor: ChatColor, forwardColor: ChatColor = backColor): String {
            return "$backColor> $forwardColor"
        }

        fun getPostgrestClient(): PostgrestClient? {
            val serviceKey = Main.pluginInstance.config.getString("supabase.serviceKey")
            val uri = Main.pluginInstance.config.getString("supabase.requestURI")
            if (serviceKey.isNullOrBlank() || uri.isNullOrBlank()) {
                Main.pluginInstance.logger.warning("config.yml の supabase.serviceKey と supabase.requestURI を確認してください。")
                return null
            }
            val endpoint = try {
                URI(uri)
            } catch (e: URISyntaxException) {
                logFailure("supabase.requestURI が不正です。", e)
                return null
            }

            // ログイン処理の待ち時間を抑え、応答喪失時に接続試行を二重記録しないようにする。
            val requestConfig = RequestConfig.custom()
                .setConnectTimeout(2, TimeUnit.SECONDS)
                .setResponseTimeout(3, TimeUnit.SECONDS)
                .build()
            return PostgrestClient(
                uri = endpoint,
                headers = mapOf("Authorization" to "Bearer $serviceKey", "apikey" to serviceKey),
                httpClient = PostgrestHttpClientApache(
                    httpClient = {
                        HttpClients.custom()
                            .setDefaultRequestConfig(requestConfig)
                            .disableAutomaticRetries()
                            .build()
                    },
                    jsonConverter = jsonConverter
                ),
                jsonConverter = jsonConverter
            )
        }
    }

    enum class PrefixType {
        PRIMARY(ChatColor.BLUE),
        SECONDARY(ChatColor.GRAY),
        SUCCESS(ChatColor.GREEN),
        WARNING(ChatColor.YELLOW, ChatColor.GOLD),
        ERROR(ChatColor.RED);

        val backColor: ChatColor
        val forwardColor: ChatColor

        constructor(backColor: ChatColor) {
            this.backColor = backColor
            this.forwardColor = backColor
        }

        constructor(backColor: ChatColor, forwardColor: ChatColor) {
            this.backColor = backColor
            this.forwardColor = forwardColor
        }
    }

    enum class MessageType(val message: String) {
        // 他プロジェクト共通メッセージ
        ARGS("${ChatColor.RED}引数が不正です。"),
        PERMISSION("${ChatColor.RED}権限がありません。"),
        PLAYER("${ChatColor.RED}プレイヤー以外は実行できません。"),
        NUMBER("${ARGS.message}数値以外を指定することはできません。"),
        OFFLINE("${ARGS.message}${ChatColor.BOLD}${ChatColor.UNDERLINE}%s${ChatColor.RESET}${ChatColor.RED} はオフラインです。")
    }

    enum class Gamemode(val gameMode: GameMode, val modeId: Int, val modeAlias: String, val modeName: String) {
        SURVIVAL(GameMode.SURVIVAL, 0, "s", "サバイバル"),
        CREATIVE(GameMode.CREATIVE, 1, "c", "クリエイティブ"),
        ADVENTURE(GameMode.ADVENTURE, 2, "a", "アドベンチャー"),
        SPECTATOR(GameMode.SPECTATOR, 3, "sp", "スペクテイター");

        companion object {

            fun getGamemode(gameMode: GameMode): Gamemode {
                for (gamemode in values())
                    if (gamemode.gameMode == gameMode)
                        return gamemode
                return SURVIVAL
            }
        }
    }

    enum class TableName(val table: String) {
        FREESERVER_USER("freeserver_user"),
        ACCESS_LOG("access_log")
    }
}
