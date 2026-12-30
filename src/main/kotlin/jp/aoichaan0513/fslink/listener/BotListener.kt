package jp.aoichaan0513.fslink.listener

import jp.aoichaan0513.fslink.Main
import jp.aoichaan0513.fslink.api.MainAPI
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.events.message.guild.GuildMessageReceivedEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.utils.MarkdownUtil
import net.luckperms.api.model.data.DataMutateResult
import net.luckperms.api.node.Node
import org.apache.commons.lang3.RandomStringUtils
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture

class BotListener : ListenerAdapter() {
    private val plugin = Main.pluginInstance
    private val channelId = plugin.config.getLong("channelId")
    private val groupName = plugin.config.getString("authedGroup", "sabamin")!!
    private val defaultGroupName = "default"
    private val pendingDiscordIds = mutableSetOf<String>()

    override fun onGuildMessageReceived(e: GuildMessageReceivedEvent) {
        if (e.author.isBot || e.isWebhookMessage || e.channel.idLong != channelId) return

        val message = e.message.contentRaw
        if (message != "連携解除" && !message.matches(Regex("[A-Za-z0-9]{6}"))) return

        // コードの発行・退出時の取り消しと同じスレッドで消費し、二重使用を防ぐ。
        MainAPI.mainExecutor.execute { handleMessage(e, message) }
    }

    private fun handleMessage(e: GuildMessageReceivedEvent, message: String) {
        val discordId = e.author.id
        // 同じ Discord アカウントの連携と解除が並行すると、権限反映の順序が逆転し得る。
        if (discordId in pendingDiscordIds) {
            sendError(e, "連携処理中です。完了までお待ちください。")
            return
        }

        val isUnlink = message == "連携解除"
        val result = if (isUnlink) {
            unlink(e)
        } else {
            val uuid = authCodes.remove(message)
            if (uuid == null) {
                sendError(e, "そのコードは見つかりませんでした。")
                return
            }
            link(e, uuid)
        }

        pendingDiscordIds.add(discordId)
        result.whenCompleteAsync({ _, error ->
            pendingDiscordIds.remove(discordId)
            if (error == null) return@whenCompleteAsync

            val operation = if (isUnlink) "連携解除" else "連携"
            MainAPI.logFailure("${operation}が未完了です。Discord ID=$discordId", error)
            val retry = if (isUnlink) {
                "再度「連携解除」を送信してください。"
            } else {
                "Minecraft で /auth を再実行し、連携済みと表示された場合は管理者にご連絡ください。"
            }
            sendError(e, "${operation}が完了しませんでした。$retry")
        }, MainAPI.mainExecutor)
    }

    private fun link(e: GuildMessageReceivedEvent, uuid: UUID): CompletableFuture<Void> {
        val discordId = e.author.id
        return MainAPI.runAsync { Main.playerAPI.link(uuid, discordId) }
            .thenCompose { changeGroup(uuid, defaultGroupName, groupName) }
            .thenRunAsync({
                saveAuth(discordId, uuid)
                completeLink(e, uuid)
            }, MainAPI.mainExecutor)
    }

    private fun unlink(e: GuildMessageReceivedEvent): CompletableFuture<Void> {
        val discordId = e.author.id
        // 前回の解除で設定を削除した後に DB 更新が失敗しても、DB の連携先を使って再試行できる。
        return MainAPI.runAsync { Main.playerAPI.findByDiscordId(discordId) }.thenCompose { user ->
            if (user == null) {
                sendError(e, "連携されていないため連携の解除ができませんでした。\nMinecraft サーバーに参加して連携を開始してください。")
                return@thenCompose CompletableFuture.completedFuture<Void>(null)
            }

            val uuid = user.mcuuid
            // 解除失敗時にも権限は戻さず、DB 更新まで完了した場合に限り成功を通知する。
            changeGroup(uuid, groupName, defaultGroupName)
                .thenRunAsync({ saveAuth(discordId, null) }, MainAPI.mainExecutor)
                .thenRunAsync({ Main.playerAPI.unlink(uuid, discordId) }, MainAPI.asyncExecutor)
                .thenRun {
                    val embed = EmbedBuilder().setTimestamp(Instant.now()).setTitle("成功")
                        .setDescription("${e.author.asMention} とMinecraft アカウントとの連携を解除しました。\nMinecraft サーバーに再度参加して認証を行うことが出来ます。")
                    e.channel.sendMessage(embed.build()).queue()
                }
        }
    }

    private fun changeGroup(uuid: UUID, from: String, to: String): CompletableFuture<Void> {
        // modifyUser の完了には保存も含まれる。再試行時はすでに目的の状態にあるノードも許容する。
        return Main.luckPerms.userManager.modifyUser(uuid) { user ->
            val removed = user.data().remove(Node.builder("group.$from").build())
            check(removed == DataMutateResult.SUCCESS || removed == DataMutateResult.FAIL_LACKS)
            val added = user.data().add(Node.builder("group.$to").build())
            check(added == DataMutateResult.SUCCESS || added == DataMutateResult.FAIL_ALREADY_HAS)
            user.primaryGroup = to
        }
    }

    private fun saveAuth(discordId: String, uuid: UUID?) {
        plugin.config.set("authedUsers.$discordId", uuid?.toString())
        plugin.saveConfig()
    }

    private fun completeLink(e: GuildMessageReceivedEvent, uuid: UUID) {
        val player = Bukkit.getOfflinePlayer(uuid)
        val name = checkNotNull(player.name)
        for (map in plugin.config.getMapList("runCommands")) {
            val cmd = (map["command"] as String).replace("{replace:player_name}", name)
                .replace("{replace:player_uuid}", uuid.toString())
            val type = map["type"] as? String ?: "console"
            val sender = if (type.equals("player", true)) player.player else null
            Bukkit.dispatchCommand(sender ?: Bukkit.getConsoleSender(), cmd)
        }

        val embed = EmbedBuilder().setTimestamp(Instant.now())
            .setThumbnail("https://minotar.net/helm/$uuid").setTitle("成功")
            .setDescription("${e.author.asMention} のDiscord アカウントを${MarkdownUtil.bold(name)}と連携しました。")
        e.channel.sendMessage(embed.build()).queue()
        val prefix = MainAPI.getPrefix(MainAPI.PrefixType.SUCCESS)
        val tag = "${ChatColor.BOLD}${e.author.asTag}${ChatColor.RESET}${ChatColor.GREEN}"
        player.player?.sendMessage("${prefix}あなたのMinecraft アカウントを${tag}と連携しました。")
    }

    private fun sendError(e: GuildMessageReceivedEvent, message: String) {
        val embed = EmbedBuilder().setTimestamp(Instant.now()).setTitle("エラー").setDescription(message)
        e.channel.sendMessage(embed.build()).queue()
    }

    companion object {
        private val authCodes = mutableMapOf<String, UUID>()

        fun issueCode(uuid: UUID): String {
            cancelAuth(uuid)
            val code = RandomStringUtils.randomAlphanumeric(6)
            authCodes[code] = uuid
            return code
        }

        fun cancelAuth(uuid: UUID) {
            authCodes.values.remove(uuid)
        }
    }
}
