package org.nlink.portrait;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;

public final class Body257Test {
    @Rule public TemporaryFolder files=new TemporaryFolder();

    @Test public void bodySlotNeverUsesOldWeightsForAffine()throws Exception{
        assertTrue(Body46.isBody(Body257.ID));
        assertTrue(Body46.isBody(Body46.EFFECT));
        assertFalse(Body46.isBody(null));
        assertFalse(Body46.isBody("face_skin_unify"));
        assertNotEquals(OrtOps.id(Body257.ID),OrtOps.id(Body46.EFFECT));
        assertEquals(Body257.SHA,OrtOps.HASH[OrtOps.id(Body257.ID)]);
        assertNotEquals(Body257.SHA,OrtOps.HASH[OrtOps.id(Body46.EFFECT)]);
        File root=files.getRoot();
        files.newFile(Body46.EFFECT+".onnx");
        try{Body257.checked(root,false);fail("old filename cannot load the new model");}
        catch(java.io.FileNotFoundException expected){assertEquals(Body257.ID,expected.getMessage());}
        files.newFile(Body257.ID+".onnx");
        try{OrtOps.verify(root,Body257.ID);fail("invalid affine model");}
        catch(IOException expected){assertTrue(expected.getMessage().contains("MODEL_CORRUPT"));}
    }

    @Test public void faceReferenceRequiresConfidentDisjointSameSubjectCells(){
        int n=BodySkin46.SIDE;
        byte[] mask=new byte[n*n];
        float[] p=new float[6*n*n],eye={128,80,20,.99f};
        assertNull(Body257.face(p,mask,eye,n,n));
        for(int y=77;y<82;y++)for(int x=126;x<131;x++)p[(y*n+x)*6+3]=.95f;
        byte[] good=Body257.face(p,mask,eye,n,n);
        assertNotNull(good);
        assertTrue((good[80*n+128]&255)>230);
        assertNull(Body257.face(p,mask,new float[]{30,80,20,.99f},n,n));
        mask[80*n+128]=(byte)255;
        assertEquals(0,Body257.face(p,mask,eye,n,n)[80*n+128]);
        mask[80*n+129]=1;
        assertNull(Body257.face(p,mask,eye,n,n));
        Arrays.fill(mask,(byte)0);
        Arrays.fill(p,.90f);
        assertNull(Body257.face(p,mask,eye,n,n));
    }

    @Test public void signedInterleavedFieldMapsToOriginalPlanarLayout()throws Exception{
        int n=BodySkin46.D;
        short[] data=new short[3*n];
        for(int i=0;i<data.length;i++)data[i]=(short)(i*109-170);
        short[] planar=Body257.planar(data,null);
        for(int i=0;i<n;i++)for(int c=0;c<3;c++)assertEquals(data[i*3+c],planar[i+c*n]);
        final int[] calls={0};
        try{Body257.planar(data,()->++calls[0]==3);fail("cancelled conversion must not publish");}
        catch(InterruptedException expected){assertEquals(3,calls[0]);}
    }
}
