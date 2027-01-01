package desu.inugram.helpers.plugins.telegram

import org.telegram.tgnet.InputSerializedData
import org.telegram.tgnet.OutputSerializedData
import org.telegram.tgnet.TLMethod
import org.telegram.tgnet.TLObject

/**
 * Stock has no class for these. Kept out of [desu.inugram.helpers.plugins.tl.TlReflect]: plugins reach
 * takeout only through `account.initTakeoutSession()`.
 * Layer 230's ids and layouts, unchanged since layer 100. Flags are computed in serializeToStream since
 * `tl_tables.txt` only covers stock classes.
 */
class TakeoutInitRequest : TLMethod<TakeoutSession>() {
    @JvmField var contacts = false
    @JvmField var messageUsers = false
    @JvmField var messageChats = false
    @JvmField var messageMegagroups = false
    @JvmField var messageChannels = false
    @JvmField var files = false

    /** flags.5 gates both */
    @JvmField var fileMaxSize = 0L

    override fun getName(): String = "account.initTakeoutSession"

    override fun serializeToStream(stream: OutputSerializedData) {
        stream.writeInt32(CONSTRUCTOR)
        var flags = 0
        if (contacts) flags = flags or (1 shl 0)
        if (messageUsers) flags = flags or (1 shl 1)
        if (messageChats) flags = flags or (1 shl 2)
        if (messageMegagroups) flags = flags or (1 shl 3)
        if (messageChannels) flags = flags or (1 shl 4)
        if (files) flags = flags or (1 shl 5)
        stream.writeInt32(flags)
        if (files) stream.writeInt64(fileMaxSize)
    }

    override fun deserializeResponseT(stream: InputSerializedData, constructor: Int, exception: Boolean): TakeoutSession? {
        if (constructor != TakeoutSession.CONSTRUCTOR) {
            if (exception) throw RuntimeException("unexpected response 0x${Integer.toHexString(constructor)} for account.initTakeoutSession")
            return null
        }
        return TakeoutSession().apply { id = stream.readInt64(exception) }
    }

    companion object {
        val CONSTRUCTOR = 0x8ef3eab0.toInt()
    }
}

/** `account.takeout#4dba4501 id:long = account.Takeout` */
class TakeoutSession : TLObject() {
    @JvmField var id = 0L

    override fun serializeToStream(stream: OutputSerializedData) {
        stream.writeInt32(CONSTRUCTOR)
        stream.writeInt64(id)
    }

    override fun toString(): String = "account.takeout"

    companion object {
        const val CONSTRUCTOR = 0x4dba4501
    }
}

/** stock's `TLMethod_invokeWithTakeout` never frees its query */
class TakeoutWrapper<T : TLObject>(private val takeoutId: Long, @JvmField val query: TLMethod<T>) : TLMethod<T>() {
    override fun getName(): String = "invokeWithTakeout(${query.name})"

    override fun serializeToStream(stream: OutputSerializedData) {
        stream.writeInt32(CONSTRUCTOR)
        stream.writeInt64(takeoutId)
        query.serializeToStream(stream)
    }

    override fun deserializeResponseT(stream: InputSerializedData, constructor: Int, exception: Boolean): T? =
        query.deserializeResponseT(stream, constructor, exception)

    override fun freeResources() = query.freeResources()

    companion object {
        val CONSTRUCTOR = 0xaca9fd2e.toInt()
    }
}
