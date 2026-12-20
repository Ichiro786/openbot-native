package bot.openbot.nativeapp.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import bot.openbot.nativeapp.protocol.PhoneApps
import bot.openbot.nativeapp.protocol.PhoneJob
import bot.openbot.nativeapp.protocol.arr
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.int
import bot.openbot.nativeapp.protocol.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.TimeZone

/** A tool call the phone can't carry out, with the code the workspace understands. */
class PhoneRefusal(val failure: PhoneApps.Failure, message: String) : Exception(message)

/**
 * Runs PHONE_* tools against Android's own calendar, contacts and location providers. Each tool checks its OS
 * permission first and answers `denied` without one. Messages never send from here: [PhoneBridge] asks the person and
 * opens the messaging app with the text filled in, so it goes only when they tap Send there.
 */
class PhoneTools(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun need(vararg permissions: String) {
        val missing = permissions.filterNot(::granted)
        if (missing.isNotEmpty()) throw PhoneRefusal(PhoneApps.Failure.Denied, "This phone hasn't allowed dusk bot to use ${what(missing.first())}.")
    }

    private fun what(permission: String) = when (permission) {
        Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR -> "the calendar"
        Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS -> "contacts"
        else -> "location"
    }

    suspend fun run(job: PhoneJob): JsonElement = withContext(Dispatchers.IO) {
        val a = job.arguments
        when (job.tool) {
            "PHONE_LIST_EVENTS" -> listEvents(time(a, "from"), time(a, "to"), a.str("calendar"))
            "PHONE_GET_EVENT" -> getEvent(id(a))
            "PHONE_FIND_FREE_TIME" -> freeTime(time(a, "from"), time(a, "to"), a.int("minutes") ?: 30)
            "PHONE_CREATE_EVENT" -> createEvent(a)
            "PHONE_UPDATE_EVENT" -> updateEvent(id(a), a)
            "PHONE_DELETE_EVENT" -> deleteEvent(id(a))
            "PHONE_RESPOND_TO_INVITE" -> respond(id(a), a.str("response").orEmpty())
            "PHONE_SEARCH_CONTACTS" -> searchContacts(a.str("query").orEmpty())
            "PHONE_GET_CONTACT" -> getContact(id(a))
            "PHONE_CREATE_CONTACT" -> createContact(a)
            "PHONE_UPDATE_CONTACT" -> updateContact(id(a), a)
            "PHONE_GET_LOCATION" -> location()
            "PHONE_FIND_PLACES_NEARBY" -> throw PhoneRefusal(PhoneApps.Failure.Unsupported, "Searching nearby places isn't available on Android phones yet. Use PHONE_GET_LOCATION and search the web instead.")
            else -> throw PhoneRefusal(PhoneApps.Failure.Unsupported, "${job.tool} isn't available on Android phones.")
        }
    }

    /** A quick read through the same code a bot's call takes, for the Test button: what this phone would answer now. */
    suspend fun check(capability: String): String = withContext(Dispatchers.IO) {
        when (capability) {
            "calendar" -> {
                val now = System.currentTimeMillis()
                val n = instances(now, now + 7 * 86_400_000L).size
                "Calendar works: $n event${if (n == 1) "" else "s"} in the next 7 days."
            }
            "contacts" -> {
                need(Manifest.permission.READ_CONTACTS)
                val n = resolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID), null, null, null)?.use { it.count } ?: 0
                "Contacts work: $n contact${if (n == 1) "" else "s"} on this phone."
            }
            "location" -> {
                val o = location() as JsonObject
                "Location works: ${o.str("place") ?: "%.3f, %.3f".format(o["latitude"].toString().toDouble(), o["longitude"].toString().toDouble())}."
            }
            "messages" -> "Messages open your messaging app with the text filled in after you say yes; nothing sends on its own."
            else -> throw PhoneRefusal(PhoneApps.Failure.Unsupported, "Not on Android.")
        }
    }

    private fun time(a: JsonObject, key: String) =
        PhoneApps.parseTime(a.str(key)) ?: throw PhoneRefusal(PhoneApps.Failure.Unsupported, "'$key' must be an ISO 8601 time with an offset.")

    private fun id(a: JsonObject) = a.str("id")?.toLongOrNull() ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "No item with that id on this phone.")

    // Calendar

    private val instanceColumns = arrayOf(
        CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        CalendarContract.Instances.AVAILABILITY,
    )

    private fun instances(from: Long, to: Long): List<Map<String, Any?>> {
        need(Manifest.permission.READ_CALENDAR)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        return resolver.query(uri, instanceColumns, null, null, "${CalendarContract.Instances.BEGIN} ASC").rows(500)
    }

    private fun listEvents(from: Long, to: Long, calendar: String?): JsonElement {
        val rows = instances(from, to).filter { calendar == null || (it[CalendarContract.Instances.CALENDAR_DISPLAY_NAME] as? String).equals(calendar, true) }
        return buildJsonObject {
            putJsonArray("events") {
                rows.take(200).forEach { r ->
                    add(buildJsonObject {
                        put("id", (r[CalendarContract.Instances.EVENT_ID] as? Long).toString())
                        put("title", r[CalendarContract.Instances.TITLE] as? String ?: "")
                        put("start", PhoneApps.formatTime(r[CalendarContract.Instances.BEGIN] as Long))
                        put("end", PhoneApps.formatTime(r[CalendarContract.Instances.END] as Long))
                        put("allDay", (r[CalendarContract.Instances.ALL_DAY] as? Long) == 1L)
                        (r[CalendarContract.Instances.EVENT_LOCATION] as? String)?.takeIf { it.isNotBlank() }?.let { put("location", it) }
                        put("calendar", r[CalendarContract.Instances.CALENDAR_DISPLAY_NAME] as? String ?: "")
                    })
                }
            }
            if (rows.size > 200) put("truncated", true)
        }
    }

    private fun getEvent(id: Long): JsonElement {
        need(Manifest.permission.READ_CALENDAR)
        val cols = arrayOf(
            CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND, CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DESCRIPTION, CalendarContract.Events.CALENDAR_DISPLAY_NAME,
        )
        val row = resolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), cols, null, null, null).rows(1).firstOrNull()
            ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "No event with that id on this phone.")
        val attendees = resolver.query(
            CalendarContract.Attendees.CONTENT_URI, arrayOf(CalendarContract.Attendees.ATTENDEE_NAME, CalendarContract.Attendees.ATTENDEE_EMAIL, CalendarContract.Attendees.ATTENDEE_STATUS),
            "${CalendarContract.Attendees.EVENT_ID} = ?", arrayOf(id.toString()), null,
        ).rows(100)
        return buildJsonObject {
            put("id", id.toString())
            put("title", row[CalendarContract.Events.TITLE] as? String ?: "")
            (row[CalendarContract.Events.DTSTART] as? Long)?.let { put("start", PhoneApps.formatTime(it)) }
            (row[CalendarContract.Events.DTEND] as? Long)?.let { put("end", PhoneApps.formatTime(it)) }
            put("allDay", (row[CalendarContract.Events.ALL_DAY] as? Long) == 1L)
            (row[CalendarContract.Events.EVENT_LOCATION] as? String)?.takeIf { it.isNotBlank() }?.let { put("location", it) }
            (row[CalendarContract.Events.DESCRIPTION] as? String)?.takeIf { it.isNotBlank() }?.let { put("notes", it.take(5000)) }
            put("calendar", row[CalendarContract.Events.CALENDAR_DISPLAY_NAME] as? String ?: "")
            putJsonArray("attendees") {
                attendees.forEach { at ->
                    add(buildJsonObject {
                        (at[CalendarContract.Attendees.ATTENDEE_NAME] as? String)?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                        (at[CalendarContract.Attendees.ATTENDEE_EMAIL] as? String)?.takeIf { it.isNotBlank() }?.let { put("email", it) }
                        put("status", attendeeStatus((at[CalendarContract.Attendees.ATTENDEE_STATUS] as? Long)?.toInt()))
                    })
                }
            }
        }
    }

    private fun attendeeStatus(s: Int?) = when (s) {
        CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED -> "accepted"
        CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED -> "declined"
        CalendarContract.Attendees.ATTENDEE_STATUS_TENTATIVE -> "tentative"
        else -> "pending"
    }

    private fun freeTime(from: Long, to: Long, minutes: Int): JsonElement {
        val busy = instances(from, to)
            .filter { (it[CalendarContract.Instances.ALL_DAY] as? Long) != 1L && (it[CalendarContract.Instances.AVAILABILITY] as? Long)?.toInt() != CalendarContract.Events.AVAILABILITY_FREE }
            .map { (it[CalendarContract.Instances.BEGIN] as Long)..(it[CalendarContract.Instances.END] as Long) }
        return buildJsonObject {
            putJsonArray("free") {
                PhoneApps.freeSlots(busy, from, to, minutes).take(50).forEach { slot ->
                    add(buildJsonObject {
                        put("start", PhoneApps.formatTime(slot.first)); put("end", PhoneApps.formatTime(slot.last + 1))
                        put("minutes", (slot.last + 1 - slot.first) / 60_000)
                    })
                }
            }
        }
    }

    /** The calendar new events go to: the primary one this phone can write, else any visible writable one. */
    private fun writableCalendar(): Long {
        val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val rows = resolver.query(
            CalendarContract.Calendars.CONTENT_URI, cols,
            "${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null,
        ).rows(50)
        val pick = rows.firstOrNull { (it[CalendarContract.Calendars.IS_PRIMARY] as? Long) == 1L } ?: rows.firstOrNull()
        return pick?.get(CalendarContract.Calendars._ID) as? Long ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "This phone has no calendar it can add events to.")
    }

    private fun eventValues(a: JsonObject, creating: Boolean) = ContentValues().apply {
        a.str("title")?.let { put(CalendarContract.Events.TITLE, it) }
        val allDay = a.bool("allDay")
        PhoneApps.parseTime(a.str("start"))?.let { put(CalendarContract.Events.DTSTART, it) }
        PhoneApps.parseTime(a.str("end"))?.let { put(CalendarContract.Events.DTEND, it) }
        allDay?.let { put(CalendarContract.Events.ALL_DAY, if (it) 1 else 0) }
        if (creating || a.containsKey("start")) put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay == true) "UTC" else TimeZone.getDefault().id)
        a.str("location")?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
        a.str("notes")?.let { put(CalendarContract.Events.DESCRIPTION, it) }
    }

    private fun addAttendees(eventId: Long, a: JsonObject) {
        a.arr("attendees")?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }?.forEach { who ->
            resolver.insert(CalendarContract.Attendees.CONTENT_URI, ContentValues().apply {
                put(CalendarContract.Attendees.EVENT_ID, eventId)
                if ('@' in who) put(CalendarContract.Attendees.ATTENDEE_EMAIL, who) else put(CalendarContract.Attendees.ATTENDEE_NAME, who)
                put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED)
                put(CalendarContract.Attendees.ATTENDEE_RELATIONSHIP, CalendarContract.Attendees.RELATIONSHIP_ATTENDEE)
            })
        }
    }

    private fun createEvent(a: JsonObject): JsonElement {
        need(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val start = time(a, "start"); val end = time(a, "end")
        if (end < start) throw PhoneRefusal(PhoneApps.Failure.Unsupported, "The event ends before it starts.")
        val values = eventValues(a, creating = true).apply { put(CalendarContract.Events.CALENDAR_ID, writableCalendar()) }
        val uri = resolver.insert(CalendarContract.Events.CONTENT_URI, values) ?: throw PhoneRefusal(PhoneApps.Failure.Unsupported, "The calendar didn't take the event.")
        val id = ContentUris.parseId(uri)
        addAttendees(id, a)
        return getEvent(id)
    }

    private fun updateEvent(id: Long, a: JsonObject): JsonElement {
        need(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val values = eventValues(a, creating = false)
        if (values.size() > 0 && resolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), values, null, null) == 0)
            throw PhoneRefusal(PhoneApps.Failure.NotFound, "No event with that id on this phone.")
        if (a.containsKey("attendees")) {
            resolver.delete(CalendarContract.Attendees.CONTENT_URI, "${CalendarContract.Attendees.EVENT_ID} = ? AND ${CalendarContract.Attendees.ATTENDEE_RELATIONSHIP} != ?",
                arrayOf(id.toString(), CalendarContract.Attendees.RELATIONSHIP_ORGANIZER.toString()))
            addAttendees(id, a)
        }
        return getEvent(id)
    }

    private fun deleteEvent(id: Long): JsonElement {
        need(Manifest.permission.WRITE_CALENDAR)
        if (resolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null) == 0)
            throw PhoneRefusal(PhoneApps.Failure.NotFound, "No event with that id on this phone.")
        return buildJsonObject { put("deleted", true); put("id", id.toString()) }
    }

    private fun respond(id: Long, response: String): JsonElement {
        need(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val status = when (response) {
            "accept" -> CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED
            "decline" -> CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
            "tentative" -> CalendarContract.Attendees.ATTENDEE_STATUS_TENTATIVE
            else -> throw PhoneRefusal(PhoneApps.Failure.Unsupported, "response must be accept, decline or tentative.")
        }
        val calendarId = resolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), arrayOf(CalendarContract.Events.CALENDAR_ID), null, null, null)
            .rows(1).firstOrNull()?.get(CalendarContract.Events.CALENDAR_ID) as? Long
            ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "No event with that id on this phone.")
        val owner = resolver.query(ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, calendarId), arrayOf(CalendarContract.Calendars.OWNER_ACCOUNT), null, null, null)
            .rows(1).firstOrNull()?.get(CalendarContract.Calendars.OWNER_ACCOUNT) as? String
        val changed = owner?.let {
            resolver.update(CalendarContract.Attendees.CONTENT_URI, ContentValues().apply { put(CalendarContract.Attendees.ATTENDEE_STATUS, status) },
                "${CalendarContract.Attendees.EVENT_ID} = ? AND ${CalendarContract.Attendees.ATTENDEE_EMAIL} = ?", arrayOf(id.toString(), it))
        } ?: 0
        if (changed == 0) throw PhoneRefusal(PhoneApps.Failure.NotFound, "That event isn't an invitation to this phone's calendar account.")
        return buildJsonObject { put("id", id.toString()); put("response", response) }
    }

    // Contacts

    private fun searchContacts(query: String): JsonElement {
        need(Manifest.permission.READ_CONTACTS)
        val q = query.trim().takeIf { it.isNotEmpty() } ?: throw PhoneRefusal(PhoneApps.Failure.Unsupported, "Say what to search for.")
        val ids = LinkedHashSet<Long>()
        fun collect(base: Uri, column: String) {
            resolver.query(Uri.withAppendedPath(base, Uri.encode(q)), arrayOf(column), null, null, null).rows(50).forEach { (it[column] as? Long)?.let(ids::add) }
        }
        collect(ContactsContract.Contacts.CONTENT_FILTER_URI, ContactsContract.Contacts._ID)
        if (PhoneApps.looksLikeNumber(q)) collect(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
        if ('@' in q) collect(ContactsContract.CommonDataKinds.Email.CONTENT_FILTER_URI, ContactsContract.CommonDataKinds.Email.CONTACT_ID)
        // Company names aren't in the name filter.
        resolver.query(
            ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID),
            "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Organization.COMPANY} LIKE ?",
            arrayOf(ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE, "%$q%"), null,
        ).rows(25).forEach { (it[ContactsContract.Data.CONTACT_ID] as? Long)?.let(ids::add) }
        return buildJsonObject { putJsonArray("contacts") { ids.take(25).forEach { id -> contact(id)?.let(::add) } } }
    }

    private fun getContact(id: Long): JsonElement {
        need(Manifest.permission.READ_CONTACTS)
        return contact(id) ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "No contact with that id on this phone.")
    }

    private fun contact(id: Long): JsonObject? {
        val rows = resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA3, ContactsContract.Contacts.DISPLAY_NAME),
            "${ContactsContract.Data.CONTACT_ID} = ?", arrayOf(id.toString()), null,
        ).rows(200)
        if (rows.isEmpty()) return null
        fun of(type: String) = rows.filter { it[ContactsContract.Data.MIMETYPE] == type }
        val name = of(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE).firstOrNull()
        return buildJsonObject {
            put("id", id.toString())
            put("name", rows.first()[ContactsContract.Contacts.DISPLAY_NAME] as? String ?: "")
            (name?.get(ContactsContract.Data.DATA2) as? String)?.let { put("givenName", it) }
            (name?.get(ContactsContract.Data.DATA3) as? String)?.let { put("familyName", it) }
            put("phones", JsonArray(of(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE).mapNotNull { (it[ContactsContract.Data.DATA1] as? String)?.let(::JsonPrimitive) }.distinct()))
            put("emails", JsonArray(of(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE).mapNotNull { (it[ContactsContract.Data.DATA1] as? String)?.let(::JsonPrimitive) }.distinct()))
            (of(ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE).firstOrNull()?.get(ContactsContract.Data.DATA1) as? String)?.let { put("organization", it) }
            (of(ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE).firstOrNull()?.get(ContactsContract.Data.DATA1) as? String)?.takeIf { it.isNotBlank() }?.let { put("notes", it.take(5000)) }
        }
    }

    private fun strings(a: JsonObject, key: String) = a.arr(key)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }

    private fun dataOps(rawRef: (ContentProviderOperation.Builder) -> ContentProviderOperation.Builder, a: JsonObject): List<ContentProviderOperation> {
        val ops = mutableListOf<ContentProviderOperation>()
        fun insert(mime: String, vararg values: Pair<String, Any?>) {
            ops += rawRef(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI))
                .withValue(ContactsContract.Data.MIMETYPE, mime).apply { values.forEach { (k, v) -> withValue(k, v) } }.build()
        }
        strings(a, "phones")?.forEach { insert(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Phone.NUMBER to it, ContactsContract.CommonDataKinds.Phone.TYPE to ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) }
        strings(a, "emails")?.forEach { insert(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Email.ADDRESS to it, ContactsContract.CommonDataKinds.Email.TYPE to ContactsContract.CommonDataKinds.Email.TYPE_OTHER) }
        a.str("organization")?.let { insert(ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Organization.COMPANY to it) }
        a.str("notes")?.let { insert(ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Note.NOTE to it) }
        return ops
    }

    private fun createContact(a: JsonObject): JsonElement {
        need(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        val given = a.str("givenName")?.trim()?.takeIf(String::isNotEmpty) ?: throw PhoneRefusal(PhoneApps.Failure.Unsupported, "A contact needs a first name.")
        val ops = arrayListOf(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null).withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, given)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, a.str("familyName")).build(),
        )
        ops += dataOps({ it.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0) }, a)
        val result = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        val rawId = result.firstOrNull()?.uri?.let(ContentUris::parseId) ?: throw PhoneRefusal(PhoneApps.Failure.Unsupported, "Contacts didn't take the new contact.")
        val contactId = resolver.query(ContentUris.withAppendedId(ContactsContract.RawContacts.CONTENT_URI, rawId), arrayOf(ContactsContract.RawContacts.CONTACT_ID), null, null, null)
            .rows(1).firstOrNull()?.get(ContactsContract.RawContacts.CONTACT_ID) as? Long
        return contactId?.let(::contact) ?: buildJsonObject { put("created", true) }
    }

    private fun updateContact(id: Long, a: JsonObject): JsonElement {
        need(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        val rawId = resolver.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts._ID), "${ContactsContract.RawContacts.CONTACT_ID} = ?", arrayOf(id.toString()), null)
            .rows(1).firstOrNull()?.get(ContactsContract.RawContacts._ID) as? Long
            ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "No contact with that id on this phone.")
        val ops = arrayListOf<ContentProviderOperation>()
        fun clear(mime: String) {
            ops += ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?", arrayOf(rawId.toString(), mime)).build()
        }
        if (a.containsKey("givenName") || a.containsKey("familyName")) {
            val current = contact(id)
            clear(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
            ops += ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, a.str("givenName") ?: current?.str("givenName"))
                .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, a.str("familyName") ?: current?.str("familyName")).build()
        }
        // Lists given replace what was there; fields not given stay.
        if (a.containsKey("phones")) clear(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
        if (a.containsKey("emails")) clear(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
        if (a.containsKey("organization")) clear(ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE)
        if (a.containsKey("notes")) clear(ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE)
        ops += dataOps({ it.withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId) }, a)
        if (ops.isNotEmpty()) resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return contact(id) ?: throw PhoneRefusal(PhoneApps.Failure.NotFound, "No contact with that id on this phone.")
    }

    /** Numbers for a contact name, for preparing a message. */
    fun numbersFor(name: String): List<Pair<String, String>> {
        if (!granted(Manifest.permission.READ_CONTACTS)) return emptyList()
        return resolver.query(
            Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name)),
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null,
        ).rows(10).mapNotNull { r -> (r[ContactsContract.CommonDataKinds.Phone.NUMBER] as? String)?.let { (r[ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME] as? String ?: name) to it } }
    }

    // Location

    @SuppressLint("MissingPermission")
    private suspend fun location(): JsonElement {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION) && !granted(Manifest.permission.ACCESS_COARSE_LOCATION)) need(Manifest.permission.ACCESS_COARSE_LOCATION)
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = manager.getProviders(true)
        if (providers.isEmpty()) throw PhoneRefusal(PhoneApps.Failure.Offline, "Location is turned off on this phone.")
        val fresh = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) withTimeoutOrNull(10_000) {
            val preferred = listOfNotNull(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            val provider = preferred.firstOrNull { it in providers } ?: providers.first()
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = android.os.CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                manager.getCurrentLocation(provider, signal, context.mainExecutor) { cont.resume(it) { _, _, _ -> } }
            }
        } else null
        val at = fresh ?: providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
            ?: throw PhoneRefusal(PhoneApps.Failure.Timeout, "The phone couldn't find its location just now.")
        @Suppress("DEPRECATION")
        val place = if (Geocoder.isPresent()) runCatching { Geocoder(context).getFromLocation(at.latitude, at.longitude, 1)?.firstOrNull() }.getOrNull() else null
        return buildJsonObject {
            put("latitude", at.latitude); put("longitude", at.longitude)
            if (at.hasAccuracy()) put("accuracyMeters", at.accuracy.toDouble())
            put("at", PhoneApps.formatTime(at.time))
            place?.let { p ->
                listOfNotNull(p.featureName?.takeIf { it != p.thoroughfare }, p.thoroughfare, p.locality, p.adminArea, p.countryName).distinct()
                    .joinToString(", ").takeIf(String::isNotEmpty)?.let { put("place", it) }
            }
        }
    }
}

/** Reads up to [limit] rows as column → value (Long, Double, String or null), closing the cursor. */
internal fun Cursor?.rows(limit: Int): List<Map<String, Any?>> = this?.use { c ->
    val out = ArrayList<Map<String, Any?>>()
    while (out.size < limit && c.moveToNext()) {
        out += (0 until c.columnCount).associate { i ->
            c.getColumnName(i) to when (c.getType(i)) {
                Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                Cursor.FIELD_TYPE_STRING -> c.getString(i)
                else -> null
            }
        }
    }
    out
}.orEmpty()

@Suppress("unused") private val keepImports = listOf(buildJsonArray { })
