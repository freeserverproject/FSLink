package jp.aoichaan0513.fslink.commands.main

import jp.aoichaan0513.fslink.Main
import jp.aoichaan0513.fslink.api.MainAPI
import jp.aoichaan0513.fslink.api.VerifiedGroups
import jp.aoichaan0513.fslink.commands.ICommand
import jp.aoichaan0513.fslink.consts.FreeserverUser
import org.bukkit.Bukkit
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.Command
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture

class CheckVerified(name: String, private val groups: VerifiedGroups) : ICommand(name) {
    override fun onPlayerCommand(sp: Player, cmd: Command, label: String, args: Array<String>) {
        if (!groups.beginCheck()) {
            sp.sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.WARNING)}連携状態を確認中です。")
            return
        }
        val uuid = sp.uniqueId
        MainAPI.runAsync { Main.playerAPI.getUsers() }
            .thenCompose { checkVerified(it) }
            .whenCompleteAsync({ _, error ->
                groups.endCheck()
                if (error != null) {
                    MainAPI.logFailure("連携状態の確認に失敗しました。", error)
                    Bukkit.getPlayer(uuid)?.sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.ERROR)}連携状態を確認できませんでした。")
                }
            }, MainAPI.mainExecutor)
    }

    private fun checkVerified(playerList: List<FreeserverUser>): CompletableFuture<Void> {
        // 大人数でも LuckPerms への一斉読み込みを避け、保存失敗は当該 UUID に閉じ込める。
        var previous = CompletableFuture.completedFuture<Void>(null)
        for (player in playerList) {
            if (player.discord_id == null) continue
            val uuid = player.mcuuid
            previous = previous.thenComposeAsync({
                groups.verify(uuid).exceptionally { error ->
                    MainAPI.logFailure("認証グループの更新に失敗しました。UUID=$uuid", error)
                    null
                }
            }, MainAPI.mainExecutor)
        }
        return previous
    }

    override fun onBlockCommand(bs: BlockCommandSender, cmd: Command, label: String, args: Array<String>) {}

    override fun onConsoleCommand(cs: ConsoleCommandSender, cmd: Command, label: String, args: Array<String>) {}

    override fun onPlayerTabComplete(sp: Player, cmd: Command, alias: String, args: Array<String>): List<String> {
        return emptyList()
    }

    override fun onBlockTabComplete(
        bs: BlockCommandSender,
        cmd: Command,
        alias: String,
        args: Array<String>
    ): List<String> {
        return emptyList()
    }

    override fun onConsoleTabComplete(
        cs: ConsoleCommandSender,
        cmd: Command,
        alias: String,
        args: Array<String>
    ): List<String> {
        return emptyList()
    }


}
