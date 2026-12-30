package jp.aoichaan0513.fslink.api

import net.luckperms.api.model.data.DataMutateResult
import net.luckperms.api.model.user.UserManager
import net.luckperms.api.node.Node
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture

class VerifiedGroups(private val plugin: JavaPlugin, private val userManager: UserManager) {
    private val groupName = plugin.config.getString("authedGroup", "sabamin")!!
    private val defaultGroupName = "default"
    private val changes = PlayerTaskQueue()
    private var excludedFromCheck: MutableSet<UUID>? = null

    fun beginCheck(): Boolean {
        if (excludedFromCheck != null) return false
        excludedFromCheck = mutableSetOf()
        return true
    }

    fun endCheck() {
        excludedFromCheck = null
    }

    fun verify(uuid: UUID) = changes.enqueue(uuid) {
        // 一覧取得後や保存待ちの間に解除が完了すると、設定からは保留状態が消えている。
        if (plugin.config.getBoolean("pendingUnlinks.$uuid") || excludedFromCheck?.contains(uuid) == true) {
            CompletableFuture.completedFuture<Void>(null)
        } else {
            changeGroup(uuid, defaultGroupName, groupName, fromCheck = true)
        }
    }

    fun grant(uuid: UUID): CompletableFuture<Void> {
        // 解除 PATCH の応答を失った場合も、未連携を条件に新しい連携が成立すれば保留を解消できる。
        clearPendingUnlink(uuid)
        return changes.enqueue(uuid) { changeGroup(uuid, defaultGroupName, groupName) }
    }

    fun revoke(uuid: UUID): CompletableFuture<Void> {
        // 再起動後も解除失敗と通常の連携を区別できるよう、権限を外す前に既存の設定へ記録する。
        plugin.config.set("pendingUnlinks.$uuid", true)
        // saveConfig() は IOException をログに残して続行するため、ここでは保存失敗を呼び出し元に返す。
        plugin.config.save(File(plugin.dataFolder, "config.yml"))
        return changes.enqueue(uuid) { changeGroup(uuid, groupName, defaultGroupName) }
    }

    fun clearPendingUnlink(uuid: UUID) {
        excludedFromCheck?.add(uuid)
        if (!plugin.config.getBoolean("pendingUnlinks.$uuid")) return
        plugin.config.set("pendingUnlinks.$uuid", null)
        plugin.saveConfig()
    }

    private fun changeGroup(uuid: UUID, from: String, to: String, fromCheck: Boolean = false): CompletableFuture<Void> {
        // modifyUser の完了には保存も含まれる。再試行時はすでに目的の状態にあるノードも許容する。
        return userManager.modifyUser(uuid) { user ->
            val removed = user.data().remove(Node.builder("group.$from").build())
            check(removed == DataMutateResult.SUCCESS || removed == DataMutateResult.FAIL_LACKS)
            val added = user.data().add(Node.builder("group.$to").build())
            check(added == DataMutateResult.SUCCESS || added == DataMutateResult.FAIL_ALREADY_HAS)

            // CheckVerified が両ノードを変更できたときだけ default を指定する意図は未確認のため維持する。
            if (!fromCheck) {
                user.primaryGroup = to
            } else if (removed == DataMutateResult.SUCCESS && added == DataMutateResult.SUCCESS) {
                user.primaryGroup = defaultGroupName
            }
        }
    }
}
