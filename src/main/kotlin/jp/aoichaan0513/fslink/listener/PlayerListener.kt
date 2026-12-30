package jp.aoichaan0513.fslink.listener

import jp.aoichaan0513.fslink.Main
import jp.aoichaan0513.fslink.api.MainAPI
import jp.aoichaan0513.fslink.api.PlayerTaskQueue
import jp.aoichaan0513.fslink.commands.main.Auth
import jp.aoichaan0513.fslink.consts.AccessLog
import jp.aoichaan0513.fslink.consts.JsonLocation
import net.md_5.bungee.api.ChatMessageType
import net.md_5.bungee.api.chat.ClickEvent
import net.md_5.bungee.api.chat.ComponentBuilder
import net.md_5.bungee.api.chat.HoverEvent
import net.md_5.bungee.api.chat.TextComponent
import org.bukkit.ChatColor
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.AsyncPlayerPreLoginEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import java.time.LocalDateTime
import java.util.concurrent.CompletableFuture

class PlayerListener : Listener {
    private val logoutSaves = PlayerTaskQueue()

    @EventHandler
    fun onPreLogin(e: AsyncPlayerPreLoginEvent) {
        // 参加に至らなかった接続試行も対象なので、登録の成否にかかわらず試行時刻で記録する。
        val uuid = e.uniqueId
        val log = AccessLog(uuid, LocalDateTime.now().toString(), e.address.hostAddress)
        try {
            Main.playerAPI.ensureUser(uuid)
        } catch (error: Exception) {
            MainAPI.logFailure("freeserver_user の登録に失敗しました。UUID=$uuid", error)
        }
        try {
            Main.playerAPI.recordAccess(log)
        } catch (error: Exception) {
            MainAPI.logFailure("access_log の記録に失敗しました。UUID=$uuid", error)
        }
    }

    @EventHandler
    fun onJoin(e: PlayerJoinEvent) {
        val p = e.player
        val user = Main.luckPerms.userManager.getUser(p.uniqueId)!!

        // 参加した際に連携されていなければメッセージを送信
        if (user.primaryGroup.equals("default", true)) {
            val textComponent1 = TextComponent("${MainAPI.getPrefix(MainAPI.PrefixType.WARNING)}${ChatColor.YELLOW}\"")
            val textComponent2 = TextComponent("${ChatColor.GOLD}${ChatColor.BOLD}/auth")
            textComponent2.hoverEvent = HoverEvent(HoverEvent.Action.SHOW_TEXT, ComponentBuilder("${ChatColor.GOLD}${ChatColor.BOLD}${ChatColor.UNDERLINE}クリックでコマンドを実行").create())
            textComponent2.clickEvent = ClickEvent(ClickEvent.Action.RUN_COMMAND, "/auth")
            val textComponent3 = TextComponent("${ChatColor.RESET}${ChatColor.YELLOW}\"と実行して連携を行ってください。")
            textComponent1.addExtra(textComponent2)
            textComponent1.addExtra(textComponent3)

            p.spigot().sendMessage(ChatMessageType.CHAT, textComponent1)
        }
    }

    @EventHandler
    fun onQuit(e: PlayerQuitEvent) {
        val uuid = e.player.uniqueId
        Auth.cancelAuth(uuid)

        // 退出後の非同期タスクでは Player や Location にアクセスできないため、ここで値を確定する。
        val location = e.player.location
        val snapshot = JsonLocation(
            location.x, location.y, location.z, location.yaw, location.pitch, location.world?.uid.toString()
        )
        logoutSaves.enqueue(uuid) {
            CompletableFuture.runAsync({ Main.playerAPI.saveLogoutLocation(uuid, snapshot) }, MainAPI.asyncExecutor)
        }.whenComplete { _, error ->
            if (error != null) MainAPI.logFailure("last_logout_location の更新に失敗しました。UUID=$uuid", error)
        }
    }
}
