# Offline ARM64 AOT kernel. Pass Halide 22.1 package dir, Android NDK, and a build directory.
from pathlib import Path
import os,sys,subprocess,shutil
source=Path(__file__).resolve().parent
tool,ndk,d=[Path(x).resolve() for x in sys.argv[1:]]
d.mkdir(exist_ok=True,parents=True)
sys.path.insert(0,str(tool/'bin'))
handles=[os.add_dll_directory(str(x)) for x in [tool/'bin/halide/bin',tool/'bin/halide_runtime.libs',tool/'tool/halide.libs']]
import halide as hl

scores=hl.ImageParam(hl.Float(32),2,'scores')
x=hl.Var('x')
def channel(c):
 v=scores[x,c]
 low=hl.f32(-3.4028234663852886e38)
 return hl.select(v>low,v,low)
a=channel(1)
b=channel(10)
best=hl.max(a,b)
terms=[hl.min(a,b)]+[channel(c) for c in range(19) if c not in (1,10)]
while len(terms)>1:
 terms=[hl.max(*terms[i:i+2]) if i+1<len(terms) else terms[i] for i in range(0,len(terms),2)]
delta=hl.clamp((best-terms[0]-hl.f32(.1))/hl.f32(1.8),0.,1.)
out=hl.Func('skin77')
out[x]=hl.cast(hl.UInt(8),hl.select(best>terms[0],255.*delta,0.))
out.vectorize(x,16,hl.TailStrategy.GuardWithIf)
target=hl.Target('arm-64-android-strict_float')
out.compile_to_static_library(str(d/'skin'),[scores],'skin77',target)
out.compile_to_assembly(str(d/'skin.s'),[scores],'skin77',target)
tools=ndk/'toolchains/llvm/prebuilt/windows-x86_64/bin'
subprocess.run([tools/'clang++.exe','--target=aarch64-linux-android29','-O3','-fPIC','-shared','-static-libstdc++','-std=c++17','-Wl,-z,max-page-size=16384','-I',d,'-I',tool/'bin/halide/include',source/'native.cpp',d/'skin.a','-Wl,-Bsymbolic','-Wl,--exclude-libs,ALL','-Wl,--version-script='+str(source/'exports.map'),'-llog','-ldl','-lm','-o',d/'libnlinkskin77.so'],check=True)

exports=subprocess.check_output([tools/'llvm-nm.exe','-D','--defined-only',d/'libnlinkskin77.so']).decode()
if [x.split()[-1] for x in exports.splitlines() if x.strip()]!=['Java_org_nlink_portrait_SkinAlpha77_compute']:
 raise RuntimeError(exports)
print(exports)
