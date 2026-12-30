package jp.aoichaan0513.fslink

import jp.aoichaan0513.fslink.api.MainAPI
import jp.aoichaan0513.fslink.api.PlayerAPI
import jp.aoichaan0513.fslink.api.VerifiedGroups
import jp.aoichaan0513.fslink.commands.ICommand
import jp.aoichaan0513.fslink.commands.main.Auth
import jp.aoichaan0513.fslink.commands.main.CheckVerified
import jp.aoichaan0513.fslink.listener.BotListener
import jp.aoichaan0513.fslink.listener.PlayerListener
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.JDABuilder
import net.dv8tion.jda.api.OnlineStatus
import net.dv8tion.jda.api.requests.GatewayIntent
import net.dv8tion.jda.api.utils.cache.CacheFlag
import net.luckperms.api.LuckPerms
import org.bukkit.Bukkit
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin


class Main : JavaPlugin() {
    companion object {

        lateinit var pluginInstance: JavaPlugin
        lateinit var botInstance: JDA

        lateinit var luckPerms: LuckPerms
        lateinit var playerAPI: PlayerAPI
    }

    override fun onEnable() {
        pluginInstance = this

        saveDefaultConfig()
        // 非同期の記録処理から Bukkit の設定を読み出さずに済むよう、起動時に接続先を確定する。
        playerAPI = PlayerAPI(MainAPI.getPostgrestClient())

        val provider = Bukkit.getServicesManager().getRegistration(LuckPerms::class.java)
        if (provider != null) {
            luckPerms = provider.provider
        } else {
            throw RuntimeException("LuckPerms not found!")
        }

        val verifiedGroups = VerifiedGroups(this, luckPerms.userManager)
        loadCommands(verifiedGroups)
        loadListeners()
        loadBot(verifiedGroups)

        Bukkit.getConsoleSender().sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SECONDARY)}プラグインを起動しました。")
    }

    override fun onDisable() {
        botInstance.shutdownNow()
        Bukkit.getConsoleSender().sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SECONDARY)}プラグインを終了しました。")
    }

    private fun loadCommands(verifiedGroups: VerifiedGroups) {
        Bukkit.getConsoleSender()
            .sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SECONDARY)}コマンドを読み込んでいます。しばらくお待ちください…")
        val hashMap = mutableMapOf<String, ICommand>(
            "auth" to Auth("auth"),
            "checkverified" to CheckVerified("checkverified", verifiedGroups)
        )
        hashMap.map { entry -> getCommand(entry.key)?.setExecutor(entry.value) }
        Bukkit.getConsoleSender()
            .sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SECONDARY)}コマンドを${hashMap.size}件読み込みました。")
        return
    }

    private fun loadListeners() {
        Bukkit.getConsoleSender()
            .sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SECONDARY)}リスナーを読み込んでいます。しばらくお待ちください…")
        val list = arrayListOf<Listener>(PlayerListener())
        list.map { listener -> Bukkit.getPluginManager().registerEvents(listener, this) }
        Bukkit.getConsoleSender()
            .sendMessage("${MainAPI.getPrefix(MainAPI.PrefixType.SECONDARY)}リスナーを${list.size}件読み込みました。")
        return
    }

    private fun loadBot(verifiedGroups: VerifiedGroups) {
        botInstance = JDABuilder.create(
            config.getString("token"),
            GatewayIntent.GUILD_MESSAGES,
            GatewayIntent.DIRECT_MESSAGES,
            GatewayIntent.GUILD_MEMBERS
        )
            .setStatus(OnlineStatus.ONLINE)
            .disableCache(CacheFlag.ACTIVITY, CacheFlag.VOICE_STATE, CacheFlag.EMOTE, CacheFlag.CLIENT_STATUS)
            .addEventListeners(BotListener(verifiedGroups))
            .build()
    }
}
