package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig

/** Per synchronous CPU export. Never create an ExportPerf trace to observe it. */
internal class RawSpool145 internal constructor(private val arm:Int) {
    companion object {
        const val ARM=2 // 0 off, 1 counters only, 2 single-ticket spool
        // Validated default path only. Lab-only switches remain scoped to Preview.
        internal val ordinary255:Boolean
            get() = !BuildConfig.NLINK_HTP14 && !BuildConfig.NLINK_GPU_CANDIDATE
        fun begin(face:PortraitHost.Session?,color:ColorLayer):RawSpool145? {
            if (ARM !in 1..2 || !ordinary255 || ExportPerf.current()!=null ||
                face?.canReadSparseAhead15()!=true || color.portrait?.active!=true || color.aes?.active!=true) return null
            val p=BaseColorRuntime.current(color)?:return null
            val field=p.portraitField?:return null
            return if(field.capture140!=null && field.session.frame===face.frame &&
                field.layer==color.portrait && (p.prediction!=null || p.former!=null))RawSpool145(ARM) else null
        }

        /** Fresh streamFullGraph P6 only. No cross-call source, face or prediction ownership.
         * This is just admission: JpegStreaming must still check the actual row, memory and disk budgets.
         * Every failed attempt drops its own colour spool. The publication source check stays upstream. */
        fun noFace187(uri:android.net.Uri,recipe:FinishRecipe,controls:FinishRecipe,
                      graph:NikonRaw.FullGraphP6,cache:java.io.File,jpegSink248:Boolean=false):RawSpool145? {
            if(ARM !in 1..2 || !ordinary255 ||
                ExportPerf.current()!=null || recipe.color.portrait!=null || controls.color.portrait!=null ||
                recipe.color.aes?.active!=true || recipe.color.aes!==controls.color.aes ||
                controls.color!=recipe.color.afterRawExposureAndBalance() ||
                graph.sourceUri!=uri || graph.sourceSha!=null || graph.file.parentFile!=cache ||
                graph.layout.width!=graph.info.width || graph.layout.height!=graph.info.height ||
                !java.nio.file.Files.isRegularFile(graph.file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
                graph.file.length()!=graph.layout.bytes)return null
            val p=BaseColorRuntime.current(controls.color)?:return null
            if((p.prediction==null && p.former==null) || p.portraitField!=null || p.hot149!=null || p.public158!=null ||
                !supports(recipe,true,p.exportRoute) || !supports(controls,true,p.exportRoute))return null
            if(!idle187(ExportPressure.packetPressure76(),RenderMemory.remainingHeap()))return null
            return RawSpool145(ARM).also {
                it.plainJpeg248=channelScope248(recipe,controls,jpegSink248)
            }
        }
        // Only the noFace187 issuer has checked the actual source, both recipes, absence
        // of a borrowed portrait, ordinary route, spare heap and an idle monitor.
        internal fun channelScope248(recipe:FinishRecipe,controls:FinishRecipe,jpegSink:Boolean):Boolean {
            fun plain(r:FinishRecipe):Boolean {
                val look=r.color.aes?:return false
                return r.export.format==StillFormat129.JPEG && r.export.sizeMode==SizeMode.SOURCE &&
                    !r.export.ultraHdr && r.color.portrait==null && (look.style!=null || look.isFormer) && look.active &&
                    look.strength in 0f..1f && look.localStrength in 0f..1f &&
                    BasicTone.needsGuide(r.color.adjust.basic)
            }
            return jpegSink && plain(recipe) && plain(controls)
        }
        internal fun idle187(p:JpegPacket76.Pressure,heap:Long)=
            p.status==QueuedMonitorPressure.PASSIVE && PortraitHost.fits120(8L shl 20,heap,p)


        internal fun hotEligible149(recipe:FinishRecipe,traced:Boolean) =
            ARM in 1..2 && ordinary255 &&
                !traced && recipe.color.portrait!=null && supports(recipe,true,AesColorRoute())

        // The production colour spool still requires a two-pass guide. A single-pass
        // JPEG may borrow the same authenticated portrait field without a colour spool.
        internal fun privateField225(recipe:FinishRecipe,traced:Boolean,route:AesColorRoute):Boolean =
            ARM in 1..2 && ordinary255 &&
                !traced && recipe.color.portrait!=null && compatible225(recipe,true,route) &&
                (recipe.export.format==StillFormat129.JPEG || BasicTone.needsGuide(recipe.color.adjust.basic))

        fun supports(recipe:FinishRecipe,physical:Boolean,route:AesColorRoute?):Boolean =
            compatible225(recipe,physical,route) && BasicTone.needsGuide(recipe.color.adjust.basic)

        private fun compatible225(recipe:FinishRecipe,physical:Boolean,route:AesColorRoute?):Boolean {
            val c=recipe.color
            return physical && route!=null && !route.gpu && !route.ready && !route.raw12Product &&
                !route.jpegStream15 && !route.bitmapExport && recipe.export.sizeMode==SizeMode.SOURCE &&
                !recipe.export.ultraHdr && recipe.photoCrop.isIdentity && recipe.photoLocal.neutral &&
                recipe.layout==LayoutLayer() && recipe.marks==MarksLayer() &&
                c.rawDevelop==RawDevelopMode.LINEAR && c.staticBase?.active!=true && c.reshape==null &&
                c.skinGuard?.active!=true && (c.portrait==null || c.portrait?.let{it.active&&!it.nativeTexture}==true) &&
                c.aes?.active==true && c.detail.neutral && c.finishing.neutral
        }
    }
    /** One synchronous attempt, not the memo. The opaque frame is supplied by this ticket's
     * FinalBinder only. The session stays under streamFullGraph's exclusive ownership. */
    internal class PublicHot195(val sha:String,val coefficients:AesCoefficients,val recipe:FinishRecipe,val liveDigest:()->String)
    internal class Hot149 private constructor(private val source:android.net.Uri,
        private val receipt:CaptureSourceJournal11.Seed135?,private val epoch:Long,
        private val input:ColorLayer,private val lease:PublicHot195?) {
        constructor(source:android.net.Uri,receipt:CaptureSourceJournal11.Seed135,epoch:Long,input:ColorLayer):
            this(source,receipt,epoch,input,null)
        constructor(source:android.net.Uri,proof:PublicHot195,epoch:Long,input:ColorLayer):
            this(source,null,epoch,input,proof)
        val public195 get()=lease!=null
        private var bound:java.lang.ref.WeakReference<PortraitHost.Session>?=null
        private var consumed=false
        fun bind(face:PortraitHost.Session,uri:android.net.Uri,color:ColorLayer){
            // Revalidate even when this is a no-face result or a whole-ticket CPU retry.
            checkEnd(face)
            if(source!=uri || input!==color)throw BaseColorUnavailable(
                BaseColorUnavailable.Reason.SOURCE_MISMATCH,"当前照片或预设已改变，未发布照片。")
            if(consumed || bound!=null){
                consumed=true;bound=null;return
            }
            bound=java.lang.ref.WeakReference(face)
        }
        fun begin(face:PortraitHost.Session,uri:android.net.Uri,color:ColorLayer,
                  graph:NikonRaw.FullGraphP6,cache:java.io.File):RawSpool145? {
            val same=!consumed && bound?.get()===face
            consumed=true;bound=null
            if(!same || uri!=source || input.portrait!==color.portrait || input.aes!==color.aes ||
                color!=input.afterRawExposureAndBalance() || graph.sourceUri!=source ||
                graph.sourceSha!=null || graph.layout.width!=face.frame.width ||
                graph.layout.height!=face.frame.height || graph.file.parentFile!=cache ||
                !java.nio.file.Files.isRegularFile(graph.file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
                graph.file.length()!=graph.layout.bytes || !face.ready149(epoch))return null
            checkEnd(face)
            if(lease!=null && (ExportPerf.current()!=null || lease.recipe.color!==input ||
                !supports(lease.recipe,true,BaseColorRuntime.current(input)?.exportRoute) ||
                !idle187(ExportPressure.packetPressure76(),RenderMemory.remainingHeap())))return null
            return RawSpool145(ARM)
        }
        fun checkEnd(face:PortraitHost.Session){
            if(!face.current149(epoch))throw BaseColorUnavailable(BaseColorUnavailable.Reason.MODEL,
                "人像模型已改变，未发布照片。")
            val same=if(lease==null)requireNotNull(receipt).matches(face.frame.sourceSha256) else {
                val owner=BaseColorRuntime.current(input)
                owner?.checkpoint?.invoke()
                owner!=null && owner.hot149===this && owner.prediction===lease.coefficients &&
                    owner.public158==null && owner.portraitField==null &&
                    face.frame.sourceSha256==lease.sha && lease.liveDigest()==lease.sha
            }
            if(!same)throw BaseColorUnavailable(
                BaseColorUnavailable.Reason.SOURCE_MISMATCH,"智能底色的原片已改变，未发布照片。")
        }
    }
    /** One public-export loan. Not valid for a cached prediction, a second attempt,
     * another binding, a different raster or a cross-ticket colour field. */
    internal class Public158(private val source:android.net.Uri,private val sha:String,
        private val input:ColorLayer,private val field:PortraitTicketField,
        private val coefficients:AesCoefficients,private val liveDigest:()->String) {
        private var attempted=false
        // A single capability under the checked field/NEF loan. Not a colour spool.
        private var direct229:ColorLayer?=null
        // A private SOLE negative result. The same copied session must reach the
        // binder and finalizer. Never infer NO_FACE from a face count or weak confidence.
        private var issuer236=false
        private var copied236:PortraitHost.Session?=null
        internal fun privateEmpty236() {
            check(!attempted && !issuer236 && source.scheme=="file" && field.capture140==null &&
                field.session.outcome==com.nikonlink.portrait.api.Outcome.NO_FACE)
            issuer236=true
        }
        internal fun copy236(ticket:PortraitTicketField,check:()->Unit,warn:(String)->Unit):PortraitHost.Session? {
            if(!issuer236)return ticket.session.copyNoFaceForTicket(ticket.modelGeneration,check,warn)
            // The outer CPU retry gets a new closed-over copy, never a second GPU permit.
            check(ticket===field && copied236?.current149(field.modelGeneration)!=true)
            if(copied236!=null){ attempted=true;direct229=null }
            val copy=checkNotNull(field.session.copyNoFaceForTicket(field.modelGeneration,check,warn))
            copied236=copy
            return copy
        }
        private fun exactEmpty236(face:PortraitHost.Session?):Boolean {
            val epoch=field.modelGeneration
            return issuer236 && face!=null && face===copied236 && face!==field.session &&
                face.frame===field.session.frame && face.outcome==com.nikonlink.portrait.api.Outcome.NO_FACE &&
                field.session.outcome==face.outcome && field.session.current149(epoch) && face.current149(epoch)
        }
        internal fun take229(color:ColorLayer,p:BaseColorRuntime.Prepared,w:Int,h:Int):Boolean {
            val matches=direct229===color
            direct229=null
            return matches && (!issuer236 || exactEmpty236(copied236)) && p.public158===this && p.prediction===coefficients &&
                p.portraitField===field && p.hot149==null && field.capture140==null &&
                field.session.frame.width==w && field.session.frame.height==h &&
                field.modelGeneration==PortraitHost.exportModelGeneration12()
        }
        fun checkEnd(face:PortraitHost.Session) {
            if(field.modelGeneration!=PortraitHost.exportModelGeneration12() ||
                (issuer236 && !exactEmpty236(face)))
                throw BaseColorUnavailable(BaseColorUnavailable.Reason.MODEL,"人像模型已改变，未发布照片。")
            if(face.frame.sourceSha256!=sha || liveDigest()!=sha)
                throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,"导出原片已改变，未发布照片。")
        }
        fun begin(face:PortraitHost.Session,uri:android.net.Uri,recipe:FinishRecipe,controls:FinishRecipe,
                  graph:NikonRaw.FullGraphP6,cache:java.io.File):RawSpool145? {
            checkEnd(face)
            direct229=null
            if(attempted)return null
            attempted=true
            val color=controls.color
            val active=BaseColorRuntime.current(color)?:return null
            if(active.public158!==this || active.prediction!==coefficients || active.portraitField!==field ||
                active.hot149!=null || field.capture140!=null || field.uri!=source.toString() ||
                field.layer!==input.portrait || input!==recipe.color || input.portrait!==color.portrait ||
                input.aes!==color.aes || color!=input.afterRawExposureAndBalance() ||
                uri!=source || graph.sourceUri!=source || graph.sourceSha!=null ||
                graph.layout.width!=face.frame.width || graph.layout.height!=face.frame.height ||
                graph.file.parentFile!=cache || !java.nio.file.Files.isRegularFile(graph.file.toPath(),
                    java.nio.file.LinkOption.NOFOLLOW_LINKS) || graph.file.length()!=graph.layout.bytes ||
                (if(issuer236) BasicTone.needsGuide(color.adjust.basic) || !exactEmpty236(face)
                 else !face.borrows158(field.session,field.modelGeneration)))return null
            if(!BasicTone.needsGuide(color.adjust.basic)){
                if(RawDirect229.accepts(controls,active) && RawDirect229.enabled(cache))direct229=color
                return null
            }
            if(!hotEligible149(controls,ExportPerf.current()!=null) || !supports(controls,true,active.exportRoute))
                return null
            // Never initiate extra disk traffic under an active monitor, heat or memory pressure.
            val pressure=ExportPressure.packetPressure76()
            if(pressure.status!=QueuedMonitorPressure.PASSIVE ||
                !PortraitHost.fits120(8L shl 20,RenderMemory.remainingHeap(),pressure))return null
            return RawSpool145(ARM)
        }
    }
    // Counts describe completed guide input, even if a later spool seal fails.
    // Keep the original SPOOL145 counters valid without enabling ExportPerf.
    internal var plainJpeg248=false
        private set
    var sharedRows166=0
    var recoveredRows166=0
    var guide=0L
    var source=0L
    var repeated=0L
    var skipped=0L
    var wrote=0L
    var read=0L
    var failed=0
    var diskDenied=false
    var used=false
    private var eligible=false
    internal var span192:RawSpan192?=null;private set
    fun request(ok:Boolean):Boolean {
        eligible=ok
        if(ok && arm==2 && BuildConfig.BUILD_TYPE=="preview") span192=RawSpan192()
        return arm==2 && ok
    }
    fun reserve(bytes:Long)=2L*bytes+(2L shl 20)
    fun report() {
        if (BuildConfig.BUILD_TYPE!="preview")return
        try {
            span192?.summary()?.let{android.util.Log.i("NLinkNikonRaw",it)}
            android.util.Log.i("NLinkNikonRaw","SPOOL145 arm=$arm eligible="+(if(eligible)1 else 0)+
                " used="+(if(used)1 else 0)+" disk="+(if(diskDenied)1 else 0)+" failed=$failed"+
                " source=$source guide=$guide final=$repeated skipped=$skipped wrote=$wrote read=$read"+
                " sharedRows166=$sharedRows166 recoveredRows166=$recoveredRows166")
        }catch(_:RuntimeException){ /* Observations do not change publish state. */ }
    }
}
