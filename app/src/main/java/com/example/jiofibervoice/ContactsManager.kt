package com.example.jiofibervoice

import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract

data class ContactItem(
    val id: String,
    val name: String,
    val number: String,
    val photoUri: String? = null
)

/**
 * Handles device contacts querying and phone number name resolution.
 */
class ContactsManager(private val context: Context) {

    fun hasContactsPermission(): Boolean {
        return context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Query all phone contacts with phone numbers.
     */
    fun getContacts(query: String = ""): List<ContactItem> {
        if (!hasContactsPermission()) {
            return emptyList()
        }

        val contactsList = mutableListOf<ContactItem>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
        )

        val selection = if (query.isNotBlank()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        } else null

        val selectionArgs = if (query.isNotBlank()) {
            arrayOf("%$query%", "%$query%")
        } else null

        val sortOrder = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"

        try {
            val cursor = context.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)
            cursor?.use {
                val idIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val photoIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI)

                val seenNumbers = HashSet<String>()
                while (it.moveToNext()) {
                    val id = if (idIdx >= 0) it.getString(idIdx) ?: "" else ""
                    val name = if (nameIdx >= 0) it.getString(nameIdx) ?: "Unknown" else "Unknown"
                    val number = if (numIdx >= 0) it.getString(numIdx) ?: "" else ""
                    val photoUri = if (photoIdx >= 0) it.getString(photoIdx) else null
                    val cleanNum = number.replace(Regex("""[^\d+]"""), "")

                    if (cleanNum.isNotEmpty() && seenNumbers.add(cleanNum)) {
                        contactsList.add(ContactItem(id, name, number, photoUri))
                    }
                }
            }
        } catch (_: Exception) {}

        return contactsList
    }

    /**
     * Resolves a contact display name from a phone number.
     */
    fun resolveContactName(number: String): String? {
        if (number.isBlank() || !hasContactsPermission()) return null

        val digitsOnly = number.replace(Regex("""[^\d]"""), "")
        val last10 = if (digitsOnly.length >= 10) digitsOnly.takeLast(10) else digitsOnly

        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val selection = "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
            val selectionArgs = arrayOf("%$last10%")

            val cursor = context.contentResolver.query(uri, projection, selection, selectionArgs, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        return it.getString(nameIdx)
                    }
                }
            }
        } catch (_: Exception) {}

        return null
    }
}
