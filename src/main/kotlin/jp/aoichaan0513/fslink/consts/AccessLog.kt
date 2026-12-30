package jp.aoichaan0513.fslink.consts

import java.util.UUID

data class AccessLog(
    val fs_user: UUID,
    val issued_at: String,
    val ip: String
)
