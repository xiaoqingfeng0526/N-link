"""N-Link LX44 Android test runner. Default is desktop-only. Does not install, connect, root or activate anything."""
import argparse,datetime,hashlib,json,re,secrets,struct,subprocess
from pathlib import Path
DEFAULT=Path("mobile-video-v1/wire")
PIN={
    "photo":"dc8265850e484c4a8b0317190d987237212a8fe7a53e1f4c613b62f7ab4b7a01",
    "video":"e8155008ed768021b62120270118b004fa989a3ad88ad350c27cff5780743d5f",
    "photo-resume":"5d8005bb930a5bc7a3e6b266313080007f77dc7b7cc6e140ec9daf4678def1d6",
    "video-resume":"2337f04cd91fc49da725f38a2634351cf57a04973faba1215f07edf9c367cba4",
    "uhd":"dd0c992a4599c57e402975a27dcf16841b44fc169c7640930fbf746a59abb508",
}
def check(ok,why):
    if not ok: raise RuntimeError(str(why))
def sha(a):return hashlib.sha256(a).hexdigest()
def cut(data):
    """Reproduce lab73's pause after the first fragment of seq 5. Only test bytes."""
    tracks=[[],[]];files=[];p=0
    while p<len(data):
        _,_,_,_,lane,n,_=struct.unpack_from("<6IQ",data,p)
        r=bytearray(data[p:p+32+n])
        if lane==1:
            j,_,_,off=struct.unpack_from("<4I",r,44)
            if j<5 or (j==5 and off==0):tracks[0].append(r)
            if j>=16:tracks[1].append(r)
        else:files.append(r)
        p+=32+n
    out=bytearray()
    for gen,records in enumerate(tracks,1):
        for i,r in enumerate(records,1):
            struct.pack_into("<I",r,12,gen)
            out.extend(r)
            if i%4==0 and (gen==2 or i!=len(records)):
                f=files.pop(0)
                struct.pack_into("<I",f,12,gen)
                out.extend(f)
    return bytes(out)
def fixtures(base):
    vectors={}
    for n,h in PIN.items():
        if n.endswith("-resume"):
            data=cut(vectors[n[:-7]])
            if (base/(n+".bin")).is_file():check(data==(base/(n+".bin")).read_bytes(),"resume bytes "+n)
        else:data=(base/(n+".bin")).read_bytes()
        check(sha(data)==h,"wire changed "+n)
        print("verified",n,len(data),h)
        vectors[n]=data
    return vectors
def device(opts,vectors):
    check(opts.serial and opts.pins and opts.out,"--serial --pins --out required")
    pins=json.loads(opts.pins.read_text("utf-8-sig"))
    app=next(p for p in pins if p+".test" in pins)
    check(re.fullmatch(r"com[.]nikonlink[.]app[.]p[a-zA-Z0-9_]+",app),"isolated target only")
    component=app+".test/com.nikonlink.app.LxSurface44"
    def adb(*args,timeout=40):
        r=subprocess.run([opts.adb,"-s",opts.serial,*args],stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout)
        check(r.returncode==0,r.stderr.decode("utf8","replace")+r.stdout.decode("utf8","replace"))
        return r.stdout.decode("utf8","replace").strip()
    def shell(*args):return adb("shell",*args)
    for pkg in (app,app+".test"):
        path=shell("pm","path",pkg).removeprefix("package:")
        check(re.fullmatch("/data/app/[A-Za-z0-9=~/._+-]+/base[.]apk",path),pkg+" APK path")
        check(shell("sha256sum",path).split()[0]==pins[pkg],"wrong app "+pkg)
    check(component in shell("pm","list","instrumentation"),component+" unavailable")
    check(not shell("pidof",app,"||","true"),"target already busy")
    token=secrets.token_hex(8)
    out=opts.out/("lx44-"+datetime.datetime.now().strftime("%Y%m%d-%H%M%S")+"-"+token)
    out.mkdir(parents=True)
    (out/"pins.json").write_text(json.dumps(pins,indent=2),"utf8")
    cases=opts.sample if opts.sample else ["probe","reject",*vectors]
    answers={}
    for n in cases:
        remote=cache=local=None
        try:
            if n!="probe":
                name="video" if n=="reject" else n
                file="nlink-lx44-"+token+"-"+name+".bin"
                local=out/file
                h=PIN[name]
                check(not shell("ls","/data/local/tmp/"+file,"2>/dev/null","||","true"),"tmp already exists")
                check(not shell("run-as",app,"ls","cache/"+file,"2>/dev/null","||","true"),"cache already exists")
                local.write_bytes(vectors[name])
                remote="/data/local/tmp/"+file
                adb("push",str(local),remote)
                check(shell("sha256sum",remote).split()[0]==h,"tmp hash mismatch")
                cache="cache/"+file
                shell("run-as",app,"cp",remote,cache)
                check(shell("run-as",app,"sha256sum",cache).split()[0]==h,"cache hash mismatch")
            log=adb("shell","am","instrument","-w","-e","sample",n,"-e","token",token,component,timeout=70)
            (out/(n+".log")).write_text(log+"\n","utf8")
            matches=re.findall(r"LX44 verdict=([A-Z_]+)",log)
            expected={"probe":"DECLARATIONS_ONLY","reject":"REJECTIONS_ONLY"}.get(n,"OFFSCREEN_OK")
            answers[n]=dict(verdict=matches,ok=matches==[expected] and "physicalScreen=NOT_TESTED" in log)
            print(n,answers[n])
            (out/"result.json").write_text(json.dumps(answers,indent=2),"utf8")
        finally:
            errors=[]
            for path,prefix in ((cache,["run-as",app]),(remote,[])):
                if path is not None:
                    try:
                        check(shell(*prefix,"sha256sum",path).split()[0]==h,"changed; retained "+path)
                        shell(*prefix,"rm",path)
                        check(not shell(*prefix,"ls",path,"2>/dev/null","||","true"),"cleanup failed "+path)
                    except Exception as e:errors.append(str(e))
            if local is not None and local.is_file() and sha(local.read_bytes())==h:local.unlink()
            with (out/"cleanup.log").open("a",encoding="utf8") as receipt:receipt.write(n+" "+str(errors or "OK")+"\n")
            check(not errors,errors)
    print("Evidence",out)
    check(all(row["ok"] for row in answers.values()),"some cases rejected or incomplete, inspect logs")
if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--wire",type=Path,default=DEFAULT)
    ap.add_argument("--run",action="store_true")
    ap.add_argument("--adb",default="adb")
    ap.add_argument("--serial")
    ap.add_argument("--pins",type=Path)
    ap.add_argument("--out",type=Path)
    ap.add_argument("--sample",nargs="+",choices=["probe","reject",*PIN])
    args=ap.parse_args()
    data=fixtures(args.wire)
    if args.run:device(args,data)
    else:print("Offline only; no device commands executed.")

