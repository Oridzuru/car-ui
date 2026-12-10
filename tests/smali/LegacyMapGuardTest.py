"""Execute the small shipped-smali preservation predicate, not the whole Android app.

Only the instructions in this pure predicate are supported; unknown instructions fail.
The original encrypted package table is decoded from its real array payloads.
Policy calls execute the actual production Java class in a JVM.
Usage: python3 .../LegacyMapGuardTest.py [path/to/q60.smali]
"""
from pathlib import Path
import json, re, subprocess, sys, tempfile

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from project import JAVA_HOME,APK_WORK,BASELINE,SOURCE
JAVA = JAVA_HOME/'bin'
path = Path(sys.argv[1]) if len(sys.argv)>1 else APK_WORK/'smali/o/q60.smali'
original = (BASELINE/'smali/o/q60.smali').read_text()
candidate = path.read_text()
packages = [None, '', 'com.byd.automap', 'com.autonavi.amapauto',
            'com.autonavi.amapautoclone', 'com.autonavi.laneguide', 'com.baidu.BaiduMap', 'com.tencent.map', 'example.music']

def original_maps(text):
    # These four payloads feed the original q60.ϕ table, retained by our scoped patch.
    def array(label):
        body = re.search(r':'+label+r'\s+\.array-data 1\s+(.*?)\.end array-data', text, re.S).group(1)
        return [int(v.rstrip('t'), 0)&255 for v in body.split()]
    result=[]
    for a,b in [('array_3c','array_3d'),('array_3e','array_3f')]:
        data,key=array(a),array(b)
        result.append(bytes(v^key[i%len(key)] for i,v in enumerate(data)).decode())
    assert result==['com.byd.automap','com.autonavi.amapauto'], result
    return result

def run_predicate(text, package, policy):
    body=re.search(r'\.method public static Ε\(Ljava/lang/String;\)Z\n(.*?)\.end method',text,re.S).group(1)
    code=[s.strip() for s in body.splitlines() if s.strip() and not s.strip().startswith(('.', '#'))]
    labels={s:i for i,s in enumerate(code) if s.startswith(':')}
    regs={'p0':package};last=None;pc=0
    for step in range(500):
        line=code[pc];pc+=1
        if line.startswith(':'):continue
        op,args=line.split(' ',1);parts=[s.strip() for s in args.split(',')]
        if op=='const-string':regs[parts[0]]=json.loads(args.split(',',1)[1].strip())
        elif op.startswith('const/'):regs[parts[0]]=int(parts[1],0)
        elif op in ('move','move-object'):regs[parts[0]]=regs[parts[1]]
        elif op.startswith('move-result'):regs[args]=last
        elif op=='sget-object':
            assert parts[1]=='Lo/q60;->ϕ:[Ljava/lang/String;'
            regs[parts[0]]=original_maps(text)
        elif op=='array-length':regs[parts[0]]=len(regs[parts[1]])
        elif op=='aget-object':regs[parts[0]]=regs[parts[1]][regs[parts[2]]]
        elif op=='add-int/lit8':regs[parts[0]]=regs[parts[1]]+int(parts[2],0)
        elif op=='if-eqz':
            if not regs[parts[0]]:pc=labels[parts[1]]
        elif op=='if-ge':
            if regs[parts[0]]>=regs[parts[1]]:pc=labels[parts[2]]
        elif op=='goto':pc=labels[args]
        elif op=='return':return bool(regs[args])
        elif op.startswith('invoke-'):
            call=re.fullmatch(r'\{([^}]+)\}, (.+)',args);argv=[regs[x.strip()] for x in call[1].split(',')];method=call[2]
            if method=='Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z':last=not argv[0]
            elif method=='Ljava/lang/String;->equals(Ljava/lang/Object;)Z':last=argv[0]==argv[1]
            elif method=='Lcom/xy/launcher/mode2/Policy;->isMap(Ljava/lang/String;)Z':last=policy[argv[0]]
            else:raise AssertionError('Unsupported call: '+method)
        else:raise AssertionError('Unsupported instruction: '+line)
    raise AssertionError('Predicate exceeded instruction bound')

with tempfile.TemporaryDirectory(prefix='zhui-map-guard-') as directory:
    tmp=Path(directory)
    probe=tmp/'PolicyProbe.java'
    probe.write_text('import com.xy.launcher.mode2.Policy; public class PolicyProbe { public static void main(String[] args) { for(String p:args) System.out.println(Policy.isMap(p.equals("<null>")?null:p)); }}')
    subprocess.run([str(JAVA/'javac'),'-d',directory,str(SOURCE/'com/xy/launcher/mode2/Policy.java'),str(probe)],check=True)
    lines=subprocess.check_output([str(JAVA/'java'),'-cp',directory,'PolicyProbe',*[p if p is not None else '<null>' for p in packages]],text=True).splitlines()
    policy=dict(zip(packages,[s=='true' for s in lines]));expected=[False,False,True,True,True,True,True,True,False]
    assert [run_predicate(original,p,policy) for p in packages]==[False,False,True,True,False,False,False,False,False]
    failures=[]
    for p,want in zip(packages,expected):
        got=run_predicate(candidate,p,policy)
        if got!=want:failures.append(f'{p!r}: preserve={got}, expected={want}')
    assert not failures, '\n'.join(failures)
    print('PASS: shipped legacy preservation predicate, 9 inputs; original two maps retained, lane/community/Baidu/Tencent protected, nonmaps unchanged.')
