"""Package only an explicit source allowlist; leave secrets and device evidence local."""
from project import *
from release import OUTPUT
import zipfile
SOURCE_DIRS=['app','scripts','tests','docs']
SOURCE_FILES=['README.md','.gitignore','local.config.example.json','requirements-dev.txt','tools/README.md','tools/manifest.json','tools/test-dependencies.json','inputs/README.md']
EXCLUDED={'.DS_Store','__pycache__'}
LOCAL_ONLY=[Path('tests/device'),Path('docs/reviews/git-state.json')]
FORBIDDEN={'.apk','.idsig','.jks','.keystore','.pass','.jar','.aar','.pyc','.class','.dex'}
def source_files():
 files=[]
 for folder in SOURCE_DIRS:
  for path in (PROJECT/folder).rglob('*'):
   relative=path.relative_to(PROJECT)
   if any(relative==local or local in relative.parents for local in LOCAL_ONLY):continue
   if path.is_file() and not path.is_symlink() and path.suffix!='.log' and not (EXCLUDED & set(relative.parts)):
    if path.suffix in FORBIDDEN:raise RuntimeError('Forbidden source archive member: '+str(path.relative_to(PROJECT)))
    files.append(path)
 for name in SOURCE_FILES:
  path=PROJECT/name;require([path]);files.append(path)
 return sorted(set(files))
def package():
 OUTPUT.mkdir(parents=True,exist_ok=True)
 archive=OUTPUT/'第二模式修改源码与测试.zip'
 files=source_files()
 with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED) as z:
  for path in files:z.write(path,path.relative_to(PROJECT))
  if z.testzip() is not None:raise RuntimeError('Source archive CRC failure')
 sums=[]
 for path in sorted(OUTPUT.iterdir()):
  if path.is_file() and path.name!='SHA256SUMS.txt' and path.suffix!='.idsig':sums.append(digest(path)+'  '+path.name)
 (OUTPUT/'SHA256SUMS.txt').write_text('\n'.join(sums)+'\n')
 print('Packaged',len(files),'source files; release manifest:',OUTPUT/'SHA256SUMS.txt')
if __name__=='__main__':package()
