package desu.inugram.helpers.plugins.tl

import desu.inugram.core.plugins.TlTables
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import org.json.JSONObject
import org.telegram.tgnet.TLEnum
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_account
import org.telegram.tgnet.tl.TL_bots
import org.telegram.tgnet.tl.TL_chatlists
import org.telegram.tgnet.tl.TL_ephemeral
import org.telegram.tgnet.tl.TL_iv
import org.telegram.tgnet.tl.TL_keyboard
import org.telegram.tgnet.tl.TL_phone
import org.telegram.tgnet.tl.TL_stars
import org.telegram.tgnet.tl.TL_stats
import org.telegram.tgnet.tl.TL_stories
import org.telegram.tgnet.tl.TL_wallet
import org.telegram.tgnet.tl.legacy.TL_legacy_message
import org.telegram.tlgen.TLGen_DraftMessage

/**
 * Rules mirrored in `sdk/types/common.d.ts`: `flags`/`flags2` are neither exposed nor accepted, cleared
 * optional fields are omitted, and assignments recompute the bit (`null`, `0`, `""`, `[]` clear it).
 * Stock's `//custom` fields (`Message.dialog_id`, `attachPath`, ...) are exposed too: reflection cannot
 * tell them from wire fields.
 */
object TlReflect {
    // fields inherited from TLObject that are runtime bookkeeping, not TL wire data
    private val EXCLUDED_FIELD_NAMES = setOf("networkType", "disableFree")

    private const val GENERATED_PACKAGE = "org.telegram.tlgen"

    private val containerClasses: List<Class<*>> = listOf(
        TLRPC::class.java,
        TL_account::class.java,
        TL_bots::class.java,
        TL_chatlists::class.java,
        TL_ephemeral::class.java,
        TL_iv::class.java,
        TL_keyboard::class.java,
        TL_phone::class.java,
        TL_stars::class.java,
        TL_stats::class.java,
        TL_stories::class.java,
        TL_wallet::class.java,
        TL_legacy_message::class.java,
    )

    private val classesByTlName: Map<String, Class<out TLObject>> by lazy { buildClassIndex() }
    private val fieldsByClass = java.util.concurrent.ConcurrentHashMap<Class<*>, Map<String, Field>>()
    private val infosByClass = java.util.concurrent.ConcurrentHashMap<Class<*>, Map<String, FieldInfo>>()
    private val wordFieldsByClass = java.util.concurrent.ConcurrentHashMap<Pair<Class<*>, Int>, java.util.Optional<Field>>()
    private val fullyScalarByClass = java.util.concurrent.ConcurrentHashMap<Class<*>, Boolean>()

    /** `Field.getGenericType()` reparses the signature on every call */
    class FieldInfo(
        val field: Field,
        val gate: TlTables.Gate?,
        val wordField: Field?,
        val isFlagWord: Boolean,
        val hiddenInTakeover: Boolean,
        val sealedInTakeover: Boolean,
        val redactedInTakeover: Boolean,
        /** drafts also ride on `Dialog`, `ForumTopic`, `savedDialog` and `updateDraftMessage`, so this keys on declared type */
        val isDraft: Boolean,
        val isInt53: Boolean,
    ) {
        val genericType: java.lang.reflect.Type = field.genericType
        val type: Class<*> = field.type

        val quotedName: String = JSONObject.quote(field.name)

        val isScalar: Boolean = type == String::class.java || type.isPrimitive

        val kind: Int = when (type) {
            java.lang.Long.TYPE -> KIND_LONG
            Integer.TYPE -> KIND_INT
            java.lang.Boolean.TYPE -> KIND_BOOL
            java.lang.Double.TYPE -> KIND_DOUBLE
            else -> KIND_OTHER
        }

        fun isPresent(obj: TLObject): Boolean = when {
            wordField == null || gate == null -> true
            gate.derived == TlTables.Gate.DERIVED_TRUTHY -> TlFlags.isPresent(field.get(obj))
            gate.derived == TlTables.Gate.DERIVED_NON_NULL -> field.get(obj) != null
            else -> (wordField.getInt(obj) and (1 shl gate.bit)) != 0
        }

        /** [value] as it has to be stored: `serializeToStream` would send an empty string or vector as present */
        fun normalize(value: Any?): Any? = when {
            gate == null || gate.derived == TlTables.Gate.DERIVED_NONE -> value
            gate.derived == TlTables.Gate.DERIVED_TRUTHY ->
                if (!type.isPrimitive && !TlFlags.isPresent(value)) null else value
            else -> if (isContainerOrText(value) && !TlFlags.isPresent(value)) null else value
        }
    }

    const val KIND_OTHER = 0
    const val KIND_LONG = 1
    const val KIND_INT = 2
    const val KIND_BOOL = 3
    const val KIND_DOUBLE = 4

    fun fieldInfos(cls: Class<*>): Map<String, FieldInfo> = infosByClass.getOrPut(cls) {
        val fields = publicFields(cls)
        val out = LinkedHashMap<String, FieldInfo>(fields.size)
        for ((name, field) in fields) {
            val gate = TlFlags.findGate(cls, name)
            out[name] = FieldInfo(
                field = field,
                gate = gate,
                wordField = gate?.let { findWordField(cls, it.word) },
                isFlagWord = TlFlags.isFlagWord(cls, name),
                hiddenInTakeover = TlFilter.hidesTakeoverField(cls, name),
                sealedInTakeover = TlFilter.decidesRedaction(cls, name),
                redactedInTakeover = TlFilter.canRedactField(cls, name),
                isDraft = field.type == TLGen_DraftMessage::class.java,
                isInt53 = TlInt53.isInt53(cls, name) && carriesLong(field),
            )
        }
        out
    }

    private fun carriesLong(field: Field): Boolean {
        if (field.type == java.lang.Long.TYPE || field.type == java.lang.Long::class.java) return true
        val generic = field.genericType as? java.lang.reflect.ParameterizedType ?: return false
        return generic.rawType == ArrayList::class.java && generic.actualTypeArguments[0] == java.lang.Long::class.java
    }

    fun isFullyScalar(cls: Class<*>): Boolean = fullyScalarByClass.getOrPut(cls) {
        val infos = fieldInfos(cls).values.filterNot { it.isFlagWord }
        infos.isNotEmpty() && infos.all { it.isScalar }
    }

    /** private in most generated classes */
    fun findWordField(cls: Class<*>, word: Int): Field? {
        val name = TlFlags.wordName(word) ?: return null
        return wordFieldsByClass.getOrPut(cls to word) {
            java.util.Optional.ofNullable(
                generateSequence(cls) { it.superclass }
                    .firstNotNullOfOrNull { owner -> owner.declaredFields.find { it.name == name && !Modifier.isStatic(it.modifiers) } }
                    ?.also { it.isAccessible = true },
            )
        }.orElse(null)
    }

    private fun buildClassIndex(): Map<String, Class<out TLObject>> {
        val out = HashMap<String, Class<out TLObject>>()
        for (container in containerClasses) {
            collectTlClasses(container, out)
        }
        for ((key, tlName) in TlTables.table.nameOverrides) {
            if (!key.startsWith('.')) continue
            out[tlName] = Class.forName(GENERATED_PACKAGE + key, false, TLObject::class.java.classLoader).asSubclass(TLObject::class.java)
        }
        return out
    }

    private fun collectTlClasses(root: Class<*>, out: MutableMap<String, Class<out TLObject>>) {
        val stack = ArrayDeque<Class<*>>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val cls = stack.removeLast()
            for (nested in cls.declaredClasses) stack.add(nested)
            if (!TLObject::class.java.isAssignableFrom(cls)) continue
            if (Modifier.isAbstract(cls.modifiers)) continue
            if (TlTables.readConstructorId(cls) == null) continue
            @Suppress("UNCHECKED_CAST")
            val tlClass = cls as Class<out TLObject>
            val tlName = TlNames.classNameToTlName(cls)
            val existing = out[tlName]
            if (existing == null) {
                out[tlName] = tlClass
            } else if (TlNames.isLayerVariant(existing.simpleName) && !TlNames.isLayerVariant(cls.simpleName)) {
                out[tlName] = tlClass
            }
        }
    }

    /** stock shadows inherited fields with a different type (`pageBlockBlockquote.caption`), and `Class.getFields()` order is unspecified */
    fun publicFields(cls: Class<*>): Map<String, Field> = fieldsByClass.getOrPut(cls) {
        val map = LinkedHashMap<String, Field>()
        var current: Class<*>? = cls
        while (current != null) {
            for (field in current.declaredFields) {
                if (!Modifier.isPublic(field.modifiers)) continue
                if (Modifier.isStatic(field.modifiers)) continue
                if (field.isSynthetic) continue
                if (field.name in EXCLUDED_FIELD_NAMES) continue
                if (field.name !in map) map[field.name] = field.also { it.isAccessible = true }
            }
            current = current.superclass
        }
        map
    }

    /** the first TL read otherwise pays for every table (Pixel 9: 85ms, mostly parsing the flag table out of the apk) */
    fun prewarm() {
        TlTables.prewarm()
        classesByTlName
    }

    fun findTlClass(tlName: String): Class<out TLObject>? = classesByTlName[tlName]

    private val enumConstants: Map<String, TLEnum> by lazy {
        TlTables.table.enumClasses
            .flatMap { Class.forName("$GENERATED_PACKAGE.$it").enumConstants!!.asList() }
            .associate { TlNames.getTlName(it as TLEnum) to it }
    }

    fun findEnumConstant(tlName: String): TLEnum? = enumConstants[tlName]

    private fun isContainerOrText(value: Any?): Boolean =
        value is String || value is ByteArray || value is Collection<*> || value is Map<*, *>

    private fun isFieldPresentForFlag(gate: TlTables.Gate?, value: Any?, written: Boolean): Boolean = when (gate?.derived) {
        TlTables.Gate.DERIVED_TRUTHY -> TlFlags.isPresent(value)
        TlTables.Gate.DERIVED_NON_NULL -> value != null
        else -> if (written) TlFlags.isWritten(value) else TlFlags.isPresent(value)
    }

    /** the other fields of a live object must stay exactly as the app had them; [written] is a plugin's non-null write */
    fun syncFlagBit(obj: TLObject, fieldName: String, written: Boolean = false) {
        val cls = obj.javaClass
        val gate = TlFlags.findGate(cls, fieldName) ?: return
        val fields = publicFields(cls)
        val wordField = findWordField(cls, gate.word) ?: return
        val present = TlFlags.isBitPresent(cls, gate) { name ->
            isFieldPresentForFlag(TlFlags.findGate(cls, name), fields[name]?.get(obj), written && name == fieldName)
        }
        val mask = 1 shl gate.bit
        val current = wordField.getInt(obj)
        wordField.setInt(obj, if (present) current or mask else current and mask.inv())
    }

    /** [items] is the vector [fieldName] held when a plugin got its handle, changed since */
    fun syncVectorField(obj: TLObject, fieldName: String, items: ArrayList<*>) {
        val info = fieldInfos(obj.javaClass)[fieldName] ?: return
        val current = info.field.get(obj)
        if (current == null || current === items) info.field.set(obj, info.normalize(items))
        syncFlagBit(obj, fieldName)
    }

    /** [written] are the fields a plugin set */
    fun syncFlags(obj: TLObject, written: Set<String> = emptySet()) {
        val cls = obj.javaClass
        val fields = publicFields(cls)
        for (word in TlFlags.getFlagWords(cls)) {
            val target = findWordField(cls, word) ?: continue
            target.setInt(obj, TlFlags.computeWord(cls, word) { field ->
                isFieldPresentForFlag(TlFlags.findGate(cls, field), fields[field]?.get(obj), field in written)
            })
        }
    }

    /** nested objects carry their own flag words */
    fun syncFlagsDeep(obj: TLObject) {
        for (field in publicFields(obj.javaClass).values) {
            when (val value = field.get(obj)) {
                is TLObject -> syncFlagsDeep(value)
                is List<*> -> for (item in value) if (item is TLObject) syncFlagsDeep(item)
            }
        }
        syncFlags(obj)
    }
}
