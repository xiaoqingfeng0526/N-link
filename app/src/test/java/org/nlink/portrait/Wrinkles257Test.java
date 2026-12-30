package org.nlink.portrait;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.FloatBuffer;

public class Wrinkles257Test {
    @Rule public final TemporaryFolder tmp=new TemporaryFolder();
    private static final float[] TEMPLATE={361.35776f,428.775f,676.0308f,437.19812f,511.61642f,
            632.0805f,394.65793f,773.4456f,609.67145f,782.88116f};

    @Test public void rejectsLegacyOrChangedModelWithoutAnOrtFallback() throws Exception {
        File file=tmp.newFile("wrinkles_v2.onnx");
        assertThrows(IOException.class,()->Wrinkles257.checked(tmp.getRoot(),false));
        assertTrue(file.renameTo(new File(tmp.getRoot(),"face_wrinkles.onnx")));
        assertThrows(IOException.class,()->Wrinkles257.checked(tmp.getRoot(),false));
        try(RandomAccessFile f=new RandomAccessFile(new File(tmp.getRoot(),"face_wrinkles.onnx"),"rw")){
            f.setLength(Wrinkles257.BYTES);
        }
        assertThrows(IOException.class,()->Wrinkles257.checked(tmp.getRoot(),false));
        assertNotEquals(Wrinkle44.MODEL,Wrinkles257.ID);
    }

    @Test public void signedInputAndResidualRespectBothHeads()throws Exception{
        assertEquals(-1f,Wrinkles257.signed(0),1e-6f);
        assertEquals(1f,Wrinkles257.signed(255),1e-6f);
        for(int i=0;i<256;i++)
            assertEquals(0,Wrinkles257.residual(i,Wrinkles257.signed(i),1,1),0);
        assertEquals(-3,Wrinkles257.residual(76,Wrinkles257.signed(100),.5f,.25f),0);
        assertEquals(0,Wrinkles257.residual(120,Wrinkles257.signed(100),0,1),0);
        assertEquals(0,Wrinkles257.residual(120,Wrinkles257.signed(100),1,0),0);
        assertThrows(IOException.class,()->Wrinkles257.finite(Float.NaN));
        assertThrows(IOException.class,()->Wrinkles257.finite(Float.POSITIVE_INFINITY));
    }

    @Test public void fivePointRollTranslationAndScaleRetainFeatureExclusions(){
        float[] p=TEMPLATE.clone();
        for(int i=0;i<10;i+=2){
            p[i]=180+.4f*TEMPLATE[i]-.3f*TEMPLATE[i+1];
            p[i+1]=90+.3f*TEMPLATE[i]+.4f*TEMPLATE[i+1];
        }
        Wrinkles257.Alignment fit=new Wrinkles257.Alignment(p);
        assertArrayEquals(TEMPLATE,fit.pt,.001f);
        assertEquals(0,fit.allow(361,429),0);
        assertEquals(0,fit.allow(676,437),0);
        assertEquals(0,fit.allow(512,655),0);
        assertEquals(0,fit.allow(502,780),0);
        assertEquals(1,fit.allow(512,280),0);
    }

    @Test public void missingCollapsedMirroredAndInvalidGeometryReject(){
        assertThrows(IllegalArgumentException.class,()->new Wrinkles257.Alignment(null));
        assertThrows(IllegalArgumentException.class,()->new Wrinkles257.Alignment(new float[10]));
        float[] p=TEMPLATE.clone();
        p[0]=TEMPLATE[2];p[2]=TEMPLATE[0];
        assertThrows(IllegalArgumentException.class,()->new Wrinkles257.Alignment(p));
        p[4]=Float.NaN;
        assertThrows(IllegalArgumentException.class,()->new Wrinkles257.Alignment(p));
    }

    @Test public void cancellationBeforePackOrModelAllocation(){
        Wrinkle44.Area a=new Wrinkle44.Area(0,0,10,10,new byte[100]);
        Wrinkles257.Alignment m=new Wrinkles257.Alignment(TEMPLATE);
        assertThrows(InterruptedException.class,()->Wrinkles257.pack(FloatBuffer.allocate(1),
                new int[100],10,10,a,m,()->true));
        assertThrows(InterruptedException.class,()->Wrinkles257.prepare(null,null,0,0,null,()->true));
    }
}
