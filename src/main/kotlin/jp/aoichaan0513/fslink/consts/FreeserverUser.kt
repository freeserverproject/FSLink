package jp.aoichaan0513.fslink.consts

import java.util.UUID

// permissions は用途と型が未確認のため、連携で取得する列に含めず DB の値も変更しない。
data class FreeserverUser(
    val mcuuid: UUID,
    val discord_id: String?
)
