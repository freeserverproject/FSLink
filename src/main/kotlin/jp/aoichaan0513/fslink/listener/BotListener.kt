package jp.aoichaan0513.fslink.listener

import io.supabase.postgrest.builder.Returning
import io.supabase.postgrest.http.PostgrestHttpException
import jp.aoichaan0513.fslink.api.MainAPI
import jp.aoichaan0513.fslink.api.MainAPI.Companion.getPostgrestClient
import jp.aoichaan0513.fslink.Main
import jp.aoichaan0513.fslink.consts.FreeserverUser
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.entities.TextChannel
import net.dv8tion.jda.api.events.message.guild.GuildMessageReceivedEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.utils.MarkdownUtil
import net.luckperms.api.model.data.DataMutateResult
import net.luckperms.api.node.Node
import net.luckperms.api.node.NodeType
import net.luckperms.api.node.types.InheritanceNode
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.scheduler.BukkitRunnable
import java.time.Instant
import java.util.*
import java.util.logging.Level


class BotListener : ListenerAdapter() {

    override fun onGuildMessageReceived(e: GuildMessageReceivedEvent) {
        val channel = e.channel
        val user = e.author
        val msg = e.message

        if (user.isBot || e.isWebhookMessage || channel.idLong != Main.pluginInstance.config.getLong("channelId")) return

        val groupName = Main.pluginInstance.config.getString("authedGroup", "sabamin")!!
        val defaultGroupName = "default"
        if (msg.contentRaw.equals("連携解除")) {
            if (Main.pluginInstance.config.contains("authedUsers.${user.id}")) {
                val uuidString = Main.pluginInstance.config.getString("authedUsers.${user.id}")
                val uuid = try {
                    UUID.fromString(uuidString)
                } catch (ex: Exception) {
                    Bukkit.getLogger().log(
                        Level.SEVERE,
                        "連携解除: UUIDの解析に失敗 discord=${user.id} value=$uuidString",
                        ex
                    )
                    sendUnexpectedError(channel)
                    return
                }
                val userManager = Main.luckPerms.userManager
                val userFuture = userManager.loadUser(uuid)

                userFuture.thenAcceptAsync { lpUser ->
                    // 解除だけ discord_id=null を送る。ここが落ちると後続の成功embedまで届かない。
                    // 先にDBを更新し、失敗時は LP/config を触らずリトライ可能にする。
                    if (!clearDiscordIdOnSupabase(uuid, user.id)) {
                        sendUnexpectedError(channel)
                        return@thenAcceptAsync
                    }

                    // コンテキスト付きノードも含めて認証グループを外す。未所持(FAIL_LACKS相当)は解除済みとして続行する。
                    lpUser.getOwnNodes(NodeType.INHERITANCE)
                        .filter { it.groupName.equals(groupName, ignoreCase = true) }
                        .forEach { lpUser.data().remove(it) }

                    // LuckPermsは default を自動で持ち直すことがあるため、既所持(FAIL_ALREADY_HAS)も成功扱い。
                    val addDefaultResult = lpUser.data().add(InheritanceNode.builder(defaultGroupName).build())
                    if (addDefaultResult != DataMutateResult.SUCCESS && addDefaultResult != DataMutateResult.FAIL_ALREADY_HAS) {
                        Bukkit.getLogger().severe(
                            "連携解除: defaultグループの付与に失敗 discord=${user.id} uuid=$uuid result=$addDefaultResult"
                        )
                        sendUnexpectedError(channel)
                        return@thenAcceptAsync
                    }

                    lpUser.primaryGroup = defaultGroupName
                    Main.luckPerms.userManager.saveUser(lpUser)

                    Main.pluginInstance.config.set("authedUsers.${user.id}", null)
                    Main.pluginInstance.saveConfig()

                    val embedBuilder = EmbedBuilder().setTimestamp(Instant.now()).setTitle("成功")
                        .setDescription("${user.asMention} とMinecraft アカウントとの連携を解除しました。\nMinecraft サーバーに再度参加して認証を行うことが出来ます。")
                    channel.sendMessage(embedBuilder.build()).queue()
                }.exceptionally { ex ->
                    // thenAcceptAsync 内の例外は CompletableFuture が握りつぶすため、ここで必ずログする
                    Bukkit.getLogger().log(Level.SEVERE, "連携解除中に例外が発生 discord=${user.id} uuid=$uuid", ex)
                    sendUnexpectedError(channel)
                    null
                }
                return
            }
            val embedBuilder = EmbedBuilder().setTimestamp(Instant.now()).setTitle("エラー")
                .setDescription("連携されていないため連携の解除ができませんでした。\nMinecraft サーバーに参加して連携を開始してください。")
            channel.sendMessage(embedBuilder.build()).queue()
            return
        } else {
            if (!msg.contentRaw.matches(Regex("([A-z0-9]{6})"))) return
            if (hashMap.containsKey(msg.contentRaw)) {
                val uuid = hashMap[msg.contentRaw]!!
                val p = Bukkit.getOfflinePlayer(uuid)
                val lpUser = Main.luckPerms.userManager.getUser(uuid)!!

                val result1 = lpUser.data().remove(Node.builder("group.${defaultGroupName}").build())
                val result2 = lpUser.data().add(Node.builder("group.${groupName}").build())
                if (result1 == DataMutateResult.SUCCESS && result2 == DataMutateResult.SUCCESS) {
                    lpUser.primaryGroup = groupName
                    Main.luckPerms.userManager.saveUser(lpUser)

                    Main.pluginInstance.config.set("authedUsers.${user.id}", uuid.toString())
                    Main.pluginInstance.saveConfig()

                    object : BukkitRunnable() {
                        override fun run() {
                            for (map in Main.pluginInstance.config.getMapList("runCommands")) {
                                val cmd = (map.get("command") as String).replace("{replace:player_name}", p.name!!)
                                    .replace("{replace:player_uuid}", uuid.toString())
                                val type = map.getOrDefault("type", "console") as String

                                Bukkit.dispatchCommand(
                                    if (type.equals(
                                            "player",
                                            true
                                        ) && p.isOnline
                                    ) p.player!! else Bukkit.getConsoleSender(), cmd
                                )
                            }
                        }
                    }.runTaskLater(Main.pluginInstance, 0)

                    val embedBuilder = EmbedBuilder().setTimestamp(Instant.now())
                        .setThumbnail("https://minotar.net/helm/${p.uniqueId}").setTitle("成功")
                        .setDescription("${user.asMention} のDiscord アカウントを${MarkdownUtil.bold(p.name!!)}と連携しました。")
                    channel.sendMessage(embedBuilder.build()).queue()

                    var response = getPostgrestClient()
                        ?.from<FreeserverUser>(MainAPI.TableName.FREESERVER_USER.table)
                        ?.update(mapOf("discord_id" to user.id))
                        ?.eq("mcuuid", uuid)
                        ?.execute()

                    Bukkit.getLogger().info("$response")

                    if (p.isOnline)
                        p.player!!.sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SUCCESS)}あなたのMinecraft アカウントを${ChatColor.BOLD}${user.asTag}${ChatColor.RESET}${ChatColor.GREEN}と連携しました。")
                    hashMap.remove(msg.contentRaw)
                    return
                } else {
                    Bukkit.getLogger().severe(
                        "連携: LuckPermsのグループ更新に失敗 discord=${user.id} uuid=$uuid remove($defaultGroupName)=$result1 add($groupName)=$result2"
                    )
                    sendUnexpectedError(channel)
                    return
                }
            } else {
                val embedBuilder =
                    EmbedBuilder().setTimestamp(Instant.now()).setTitle("エラー").setDescription("そのコードは見つかりませんでした。")
                channel.sendMessage(embedBuilder.build()).queue()
            }
            return
        }
    }

    /**
     * 連携解除時のみ discord_id を null にする。
     * postgrest-kt は非2xxで PostgrestHttpException を投げる（メッセージは status のみで body は data 側）。
     */
    private fun clearDiscordIdOnSupabase(uuid: UUID, discordId: String): Boolean {
        val client = getPostgrestClient()
        if (client == null) {
            Bukkit.getLogger().severe("連携解除: Postgrestクライアントを作成できません。config.ymlのsupabase設定を確認してください discord=$discordId")
            return false
        }

        return try {
            val response = client.from<FreeserverUser>(MainAPI.TableName.FREESERVER_USER.table)
                .update(mapOf("discord_id" to null as String?), returning = Returning.MINIMAL)
                .eq("mcuuid", uuid)
                .execute()
            Bukkit.getLogger().info("連携解除: supabase update discord=$discordId uuid=$uuid status=${response.status} body=${response.body}")
            true
        } catch (ex: PostgrestHttpException) {
            Bukkit.getLogger().log(
                Level.SEVERE,
                "連携解除: Supabase更新に失敗 discord=$discordId uuid=$uuid status=${ex.status} body=${ex.data}",
                ex
            )
            false
        } catch (ex: Exception) {
            Bukkit.getLogger().log(Level.SEVERE, "連携解除: Supabase通信に失敗 discord=$discordId uuid=$uuid", ex)
            false
        }
    }

    private fun sendUnexpectedError(channel: TextChannel) {
        val embedBuilder = EmbedBuilder().setTimestamp(Instant.now()).setTitle("エラー")
            .setDescription("予期しないエラーが発生しました。")
        channel.sendMessage(embedBuilder.build()).queue()
    }

    companion object {
        val hashMap = mutableMapOf<String, UUID>()
    }
}