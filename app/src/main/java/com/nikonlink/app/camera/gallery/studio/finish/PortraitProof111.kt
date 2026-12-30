package com.nikonlink.app.camera.gallery.studio.finish

/** Session-only proof tied to a full read. Never persisted or passed to a ticket or another source. */
internal data class PortraitStamp111(
    val source:String, val volume:String, val version:String, val id:Long, val generation:Long,
    val device:Long,val inode:Long,val bytes:Long,val modified:Long,val mNanos:Long,
    val changed:Long,val cNanos:Long,
) {
    fun strong()=source.isNotBlank()&&volume.isNotBlank()&&version.isNotBlank()&&id>0&&generation>0&&
        device>0&&inode>0&&bytes>0&&modified>0&&changed>0&&
        mNanos in 1L..999_999_999L&&cNanos in 1L..999_999_999L&&
        mNanos%1_000_000!=0L&&cNanos%1_000_000!=0L
}

internal class PortraitProof111 private constructor(
    private val stamp:PortraitStamp111, private val sourceSha:String, private val model:Long
) {
    companion object {
        fun pin(before:PortraitStamp111?, after:PortraitStamp111?, digest:String, epoch:Long):PortraitProof111? =
            if(before!=null && before.strong() && before==after && digest.matches(Regex("[a-f0-9]{64}")))
                PortraitProof111(before,digest,epoch)
            else null
    }
    /** Any ambiguity must go through the original SHA code. */
    fun matches(now:PortraitStamp111?, digest:String, epoch:Long)=
        sourceSha==digest && model==epoch && stamp==now
}
