"""Developer-only regeneration of weight-free layouts, not required to build.
Pass a private directory containing <id>.source files as pinned in sources.tsv,
plus literal.onnx (FiveK exported without folding with all weights supplied as
initializers). Other reference graphs come from a locally prepared full build.
Run under normal Python with assertions enabled. No network or model uploads.
"""
if not __debug__:
    raise RuntimeError("Layout generation requires verification")
from pathlib import Path
import hashlib,gzip,struct,sys
import onnx
from onnx.numpy_helper import to_array
import numpy as np
folder=Path(sys.argv[1])
assets=Path("app/src/main/assets/ai-default")
dest=Path("app/src/direct/assets/first-run")
pins={x[0]:x[1:] for x in [s.split('\t') for s in (dest/'sources.tsv').read_text().splitlines()]}
def make(name):
    sizes=pins[name]
    src=(folder/(name+'.source')).read_bytes()
    ref=((folder/'literal.onnx') if name=='fivek' else assets/(name+'.onnx')).read_bytes()
    assert hashlib.sha256(src).hexdigest()==sizes[1] and hashlib.sha256(ref).hexdigest()==sizes[3]
    buf=bytearray(ref)
    rows=[]
    def emit(mode,offset,d,length,x=0,y=0):
        assert offset>=0 and d>=0 and d+length<=len(buf) and length>0
        rows.append((mode,offset,d,length,x,y))
        buf[d:d+length]=bytes(length)
    def location(data,proto,tensor):
        assert data
        p=proto.find(tensor.SerializeToString())
        q=tensor.SerializeToString().find(data)
        assert p>=0 and q>=0, tensor.name
        return p+q
    model=onnx.load_from_string(ref)
    if name in ('person','sky'):
        a={t.name.removesuffix('__fp16'):t for t in onnx.load_from_string(src).graph.initializer}
    b={t.name:t for t in model.graph.initializer}
    for key,t in b.items():
        if name=='fivek':
            emit(0,src.find(t.raw_data),location(t.raw_data,ref,t),len(t.raw_data))
        elif name=='selfie6_v1':
            if key.endswith('s') or key=='axis2': continue # fixed resize/reshape axes
            data=to_array(t)
            outer=0
            if key.endswith('w'):
                for outer in [data.shape[0],1]:
                    r=data.reshape(outer,data.shape[0] if outer==1 else data.shape[1],-1)
                    raw=r.transpose(0,2,1).copy().tobytes()
                    if raw in src:break
            else:raw=t.raw_data
            emit(2 if outer else 0,src.find(raw),location(t.raw_data,ref,t),len(raw),outer,r.shape[1] if outer else 0)
        elif key.endswith('_quantized'):
            original=a[key[:-10]]
            assert original.data_type==10
            scale=b[key[:-10]+'_scale']
            assert not np.any(to_array(b[key[:-10]+'_zero_point']))
            d=location(to_array(scale).tobytes(),ref,scale)
            buf[d:d+len(scale.float_data)*4]=bytes(len(scale.float_data)*4)
            emit(1,location(original.raw_data,src,original),location(t.raw_data,ref,t),len(t.raw_data),len(scale.float_data),d)
        elif key in a and t.raw_data:
            assert a[key].raw_data==t.raw_data
            emit(0,location(t.raw_data,src,a[key]),location(t.raw_data,ref,t),len(t.raw_data))
        else:
            assert key.endswith(('_scale','_zero_point')) or t.data_type==7 or to_array(t).size==0
    clean=onnx.load_from_string(bytes(buf))
    for t in clean.graph.initializer:
        if t.data_type!=7 and not (name=='selfie6_v1' and t.name.endswith('s')):assert not np.any(to_array(t)),t.name
    result=struct.pack('>ii',len(rows),len(buf))+b''.join(struct.pack('>iiiiii',*row) for row in rows)+buf
    compressed=gzip.compress(result,compresslevel=6,mtime=0)
    (dest/(name+'.layout.bin')).write_bytes(compressed)
    print(name,len(rows),len(compressed))
for name in ['fivek','selfie6_v1','person','sky']:make(name)
