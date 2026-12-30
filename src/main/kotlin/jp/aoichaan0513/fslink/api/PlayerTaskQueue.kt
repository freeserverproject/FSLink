package jp.aoichaan0513.fslink.api

import java.util.UUID
import java.util.concurrent.CompletableFuture

class PlayerTaskQueue {
    private val pending = mutableMapOf<UUID, CompletableFuture<Void>>()

    // 呼び出しと後続処理の開始をメインスレッドに揃え、Bukkit の状態を待ち合わせ後にも確認できるようにする。
    fun enqueue(uuid: UUID, task: () -> CompletableFuture<Void>): CompletableFuture<Void> {
        // 失敗は各呼び出し元に返すが、前回の失敗で次の保存や再試行を止めない。
        val ready = pending[uuid]?.handleAsync({ _, _ -> Unit }, MainAPI.mainExecutor)
            ?: CompletableFuture.completedFuture(Unit)
        val current = ready.thenCompose { task() }
        pending[uuid] = current
        current.whenCompleteAsync({ _, _ -> pending.remove(uuid, current) }, MainAPI.mainExecutor)
        return current
    }
}
