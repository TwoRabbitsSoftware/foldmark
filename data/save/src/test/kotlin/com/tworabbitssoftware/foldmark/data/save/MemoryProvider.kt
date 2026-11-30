// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.data.files.TargetIo
import com.tworabbitssoftware.foldmark.testing.fakeprovider.MemoryTargetIo
import com.tworabbitssoftware.foldmark.testing.scenarios.ProviderControl

/** The user's file in the in-memory provider, for the plain unit-test run of the scenarios. */
class MemoryProvider(preset: String, original: ByteArray) : ProviderControl {
    private val memory = MemoryTargetIo()
    override val address = "mem://provider/document/Cacak.pdf"
    private val doc = memory.addPreset(address, preset, original)
    override val io: TargetIo = memory

    override fun bytes(): ByteArray = doc.bytes
    override fun modified(): Long? = doc.modified
    override fun writeSessions(): Int = doc.writeSessions

    override fun replaceExternally(bytes: ByteArray, keepTime: Boolean) = memory.replaceExternally(address, bytes, keepTime)

    override fun setGone(gone: Boolean) {
        doc.gone = gone
    }

    override fun newDocument(name: String): String {
        val a = "mem://provider/document/$name.pdf"
        memory.add(a, ByteArray(0))
        return a
    }

    override fun bytesOf(address: String): ByteArray = memory.doc(address).bytes

    /** The file is there (it can be described) but cannot be read. */
    fun setUnreadable(unreadable: Boolean) {
        doc.readsFail = unreadable
    }

    override fun allowLaterWrites() {
        doc.laterWrites = MemoryTargetIo.Later.Honest
    }
}
