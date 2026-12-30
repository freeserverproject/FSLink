package jp.aoichaan0513.fslink.commands.main

import jp.aoichaan0513.fslink.Main
import jp.aoichaan0513.fslink.api.MainAPI
import jp.aoichaan0513.fslink.commands.ICommand
import jp.aoichaan0513.fslink.consts.FreeserverUser
import net.luckperms.api.model.data.DataMutateResult
import net.luckperms.api.node.Node
import org.bukkit.Bukkit
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.Command
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player

class CheckVerified(name: String) : ICommand(name) {
    override fun onPlayerCommand(sp: Player, cmd: Command, label: String, args: Array<String>) {
        val uuid = sp.uniqueId
        MainAPI.runAsync { Main.playerAPI.getUsers() }.whenCompleteAsync({ playerList, error ->
            if (error != null) {
                MainAPI.logFailure("連携一覧の取得に失敗しました。", error)
                Bukkit.getPlayer(uuid)?.sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.ERROR)}連携一覧を取得できませんでした。")
                return@whenCompleteAsync
            }
            checkVerified(playerList)
        }, MainAPI.mainExecutor)
    }

    private fun checkVerified(playerList: List<FreeserverUser>) {
        val userManager = Main.luckPerms.userManager
        val groupName = Main.pluginInstance.config.getString("authedGroup", "sabamin")!!
        val defaultGroupName = "default"
        val logger = Main.pluginInstance.logger

        for (player in playerList) {
            if (player.discord_id == null) {
                logger.info("${player.mcuuid} is not verified.")
                continue
            }
            userManager.loadUser(player.mcuuid).thenAcceptAsync { lpUser ->
                val result1 = lpUser.data().remove(Node.builder("group.$defaultGroupName").build())
                val result2 = lpUser.data().add(Node.builder("group.$groupName").build())
                if (result1 == DataMutateResult.SUCCESS && result2 == DataMutateResult.SUCCESS) {
                    // 認証グループ追加後に default を指定する意図が未確認のため、既存の挙動を維持する。
                    lpUser.primaryGroup = defaultGroupName
                    userManager.saveUser(lpUser)
                    logger.info("The discordID of ${player.mcuuid} is ${player.discord_id}.")
                } else {
                    logger.severe("予期しないエラーが発生しました")
                }
            }
        }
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
