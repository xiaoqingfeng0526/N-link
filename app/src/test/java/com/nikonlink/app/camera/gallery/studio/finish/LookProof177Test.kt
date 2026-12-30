package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class LookProof177Test {
    private fun testFiles(block:(File,File,String,FinishRecipe)->Unit) {
        val root=Files.createTempDirectory("test-auto177").toFile()
        try {
            val assets=File(root,"finish-assets").apply{mkdirs()}
            for(kind in listOf("np3","cube")){
                val bytes=ByteArray(if(kind=="np3")978 else 98765){it.toByte()}
                val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
                val file=File(assets,"$hash.$kind").apply{writeBytes(bytes)}
                val unbound=if(kind=="cube")ColorLayer(ColorSource.CUBE,cubePath=file.path)
                    else ColorLayer(ColorSource.NP3,np3=Np3Ref(file.path,"","Vintage",true))
                block(root,file,hash,FinishRecipe(color=unbound))
            }
        }finally{root.deleteRecursively()}
    }
    private fun relocate(r:FinishRecipe,f:File)=r.copy(color=r.color.let{c->
        c.copy(cubePath=c.cubePath?.let{f.path},np3=c.np3?.copy(path=f.path))})
    @Test fun validManagedOnly()=testFiles {root,file,sha,r->
        val copy=LookProof177.bind(r,root){}
        assertEquals(sha,copy.color.np3?.sha256?:copy.color.cubeSha256)
        assertEquals("",r.color.np3?.sha256?:r.color.cubeSha256)
        assertSame(copy,LookProof177.bind(copy,root){error("should not rescan a digest-bearing look")})
        val foreign=file.copyTo(File(root,"side/finish-assets/"+file.name))
        for(bad in listOf(foreign,File(root,"side/../finish-assets/"+file.name),File(root,"other."+file.extension)))
            assertThrows(IllegalArgumentException::class.java){LookProof177.bind(relocate(r,bad),root){}}
    }
    @Test fun missingChangedAndRecovered()=testFiles {root,file,_,r->
        val data=file.readBytes()
        val timestamp=file.lastModified()
        file.writeBytes(data.clone().also{it[4]=0})
        assertTrue(file.setLastModified(timestamp))
        assertThrows(IllegalArgumentException::class.java){LookProof177.bind(r,root){}}
        assertTrue(file.delete())
        assertThrows(IllegalArgumentException::class.java){LookProof177.bind(r,root){}}
        file.writeBytes(data)
        assertNotEquals(r,LookProof177.bind(r,root){})
    }
    @Test fun callerCancellationStopsRecovery()=testFiles {root,_,_,r->
        var n=0
        assertThrows(CancellationException::class.java){
            LookProof177.bind(r,root){if(++n==2)throw CancellationException()}
        }
        assertEquals(2,n)
        assertNotEquals(r,LookProof177.bind(r,root){})
    }
}
