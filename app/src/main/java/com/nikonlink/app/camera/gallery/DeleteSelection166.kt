package com.nikonlink.app.camera.gallery

/**
 * Deletion authority is captured when the user selects a tile, not when the
 * confirmation sheet opens. Keep the existing non-destructive selection intact.
 * StateFlow's card and tile lists are immutable snapshots. Index once per page
 * rather than recomputing a full-card pairing plan on every drag event.
 */
internal class DeleteSelection166 {
    private data class Pick(val wire:IntakeWire, val row:CameraFile,
                            val mergedJpeg:CameraFile?, val rawOfJpeg:CameraFile?)
    private class Index(val files:List<CameraFile>, val tiles:List<CameraFile>) {
        val card=files.associateBy { it.handle }
        val visible=tiles.associateBy { it.handle }
        private val rawByJpeg by lazy(LazyThreadSafetyMode.NONE) {
            files.groupBy { it.storageId }.values.flatMap {
                RawJpegPairing.plan(it).rawOfJpeg.entries
            }.associate { it.key to it.value }
        }
        fun pick(wire:IntakeWire?, handle:Int):Pick? {
            if(wire==null || card.size!=files.size || visible.size!=tiles.size)return null
            val row=card[handle]?:return null
            val tile=visible[handle]?:return null
            if(tile!=row && tile.copy(pairedJpegHandle=null)!=row)return null
            val jpeg=tile.pairedJpegHandle?.let { card[it]?:return null }
            val raw=if(row.format==CameraFileFormat.JPEG)rawByJpeg[handle]?.let { card[it] } else null
            return Pick(wire,row,jpeg,raw)
        }
    }

    // A missing/ambiguous row stays untrusted until explicitly re-selected.
    private val pins=mutableMapOf<Int,Pick?>()
    private var cached:Index?=null
    private fun index(files:List<CameraFile>,tiles:List<CameraFile>)=
        cached?.takeIf { it.files===files && it.tiles===tiles } ?: Index(files,tiles).also { cached=it }

    fun record(handles:Set<Int>, wire:IntakeWire?, files:List<CameraFile>, tiles:List<CameraFile>) {
        if(handles.isEmpty()){pins.clear();cached=null;return}
        pins.keys.retainAll(handles)
        for(h in handles)if(!pins.containsKey(h))pins[h]=index(files,tiles).pick(wire,h)
    }

    fun targets(handles:Set<Int>, selected:List<CameraFile>, wire:IntakeWire?, files:List<CameraFile>,
                tiles:List<CameraFile>, merge:Boolean, rawOnly:Boolean):List<CameraFile> {
        if(wire==null || handles.isEmpty() || selected.size!=handles.size ||
            handles!=pins.keys || selected.mapTo(hashSetOf()){it.handle}!=handles)return emptyList()
        val now=index(files,tiles)
        for(item in selected){
            val pin=pins[item.handle]?:return emptyList()
            val current=now.pick(wire,item.handle)?:return emptyList()
            if(pin.wire!=wire || item!=pin.row || item!=current.row ||
                pin.mergedJpeg!=current.mergedJpeg ||
                (rawOnly && pin.rawOfJpeg!=current.rawOfJpeg))return emptyList()
        }
        return if(rawOnly)rawSelection47(selected,files)
               else CardDeletion.targets164(selected,files,if(merge)tiles else null)
    }
}
