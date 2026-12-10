"""Bounded application identity and path changes for the user's coexist copy."""
import struct,re
OLD_PACKAGE='com.autonavi.amapauto'
PACKAGE='com.autonavi.amapui95'
OLD_ROOT='amapauto9'
ROOT='amapui095'
AUTHORITIES={OLD_PACKAGE+'.provider.search':PACKAGE+'.provider.search',OLD_PACKAGE+'.adiuprovider':PACKAGE+'.adiuprovider','com.autonavi.amapautolite.provider.socol':PACKAGE+'.provider.socol',OLD_PACKAGE+'.bootstrap.fileProvider':PACKAGE+'.bootstrap.fileProvider'}
PERMISSION=OLD_PACKAGE+'.permission.WRITE_CONTENTPROVIDER'

def patch_smali_paths(text):
 pattern=r'(const-string(?:/jumbo)? [^,]+, "|\.field[^\n=]*= ")(.*?)(")'
 return re.sub(pattern,lambda m:m[1]+m[2].replace(OLD_ROOT,ROOT).replace('amapautolog',ROOT+'log')+m[3],text)

def patch_smali(text,relative):
 for original,replacement in AUTHORITIES.items():
  text=text.replace('"'+original+'"','"'+replacement+'"').replace('content://'+original,'content://'+replacement)
 text=text.replace('"'+PERMISSION+'"','"'+PACKAGE+'.permission.WRITE_CONTENTPROVIDER"')
 text=patch_smali_paths(text)
 if relative=='smali/s1.smali':
  marker='const-string v4, "amapauto"'
  if text.count(marker)!=1:raise RuntimeError('Legacy data-root fallback anchor mismatch')
  text=text.replace(marker,'const-string v4, "'+ROOT+'"')
 if relative in ['smali/v2.smali','smali/lw.smali','smali/p70.smali','smali/q3.smali']:
  marker='"'+OLD_PACKAGE+'"'
  if text.count(marker)!=1:raise RuntimeError('Self identity anchor mismatch: '+relative)
  text=text.replace(marker,'"'+PACKAGE+'"')
 if relative=='smali/q3.smali':
  marker='invoke-static {p0}, Lcom/autonavi/common/tool/b;->e(Landroid/content/Context;)Z'
  if text.count(marker)!=1:raise RuntimeError('Local startup identity anchor mismatch')
  text=text.replace(marker,'invoke-static {}, Lcom/autonavi/common/tool/b;->O()V\n\n    invoke-static {p0}, Lcom/carui/amapcompat/OwnIdentity;->verify(Landroid/content/Context;)Z')
 return text

def canonical_smali(text):
 """DEX reassembly may omit encoded static zero values; preserve every other byte."""
 def field(m):
  declaration,value=m[1],m[2]
  if ' static ' not in declaration:return m[0]
  typ=declaration.split(':',1)[1]
  if (value=='null' and typ.startswith(('L','['))) or (typ=='Z' and value=='false') or (typ=='I' and value=='0x0') or (typ=='J' and value=='0x0L'):return declaration
  return m[0]
 return re.sub(r'^(\.field [^\n=]+?) = (null|false|0x0L|0x0)$',field,text,flags=re.M)

def patch_native_paths(data):
 if len(data)<64 or data[:7]!=b'\x7fELF\x02\x01\x01':raise ValueError('Expected little-endian ELF64')
 header=struct.unpack_from('<16sHHIQQQIHHHHHH',data,0)
 if header[2]!=183:raise ValueError('Expected arm64 ELF')
 ranges=[]
 if header[10]:
  if header[9]!=56 or header[5]+header[10]*56>len(data):raise ValueError('Invalid LOAD table')
  for i in range(header[10]):
   p=struct.unpack_from('<IIQQQQQQ',data,header[5]+i*56)
   if p[0]==1 and p[1]&4 and not p[1]&1:
    if p[2]+p[5]>len(data):raise ValueError('Invalid data LOAD bounds')
    ranges.append((p[2],p[5]))
 offset,count,names_index=header[6],header[12],header[13]
 # Standard ELF files can place read-only strings inside an RX LOAD segment.
 # Use valid non-executable sections there; packed files use data LOADs above.
 valid_sections=header[11]==64 and count and offset+count*64<=len(data) and names_index<count
 if not header[10] and not valid_sections:raise ValueError('Invalid ELF sections')
 if valid_sections:
  sections=[struct.unpack_from('<IIQQQQIIQQ',data,offset+i*64) for i in range(count)]
  names=sections[names_index];names_data=data[names[4]:names[4]+names[5]]
  for section in sections:
   name=names_data[section[0]:].split(b'\0',1)[0]
   if name==b'.rodata' and section[1]==1 and section[2]&2 and not section[2]&4:
    if section[4]+section[5]>len(data):raise ValueError('Invalid rodata bounds')
    if header[10]:
     loads=[struct.unpack_from('<IIQQQQQQ',data,header[5]+i*56) for i in range(header[10])]
     if not any(p[0]==1 and p[1]&4 and p[2]<=section[4] and section[4]+section[5]<=p[2]+p[5] for p in loads):continue
    ranges.append((section[4],section[5]))
 result=bytearray(data);changes=[];seen=set()
 for start,size in ranges:
  chunk=data[start:start+size]
  pairs=[(OLD_ROOT,ROOT),('/data/data/'+OLD_PACKAGE,'/data/data/'+PACKAGE),('/Android/data/'+OLD_PACKAGE,'/Android/data/'+PACKAGE)]
  for encoding in ['utf-8','utf-16le']:
   for original,replacement in pairs:
    before,after=original.encode(encoding),replacement.encode(encoding)
    if len(before)!=len(after):raise ValueError('Relocation cannot change ELF layout')
    for match in re.finditer(re.escape(before),chunk):
     absolute=start+match.start()
     if absolute in seen:continue
     seen.add(absolute);result[absolute:absolute+len(before)]=after;changes.append({'offset':absolute,'before':original,'after':replacement,'encoding':encoding})
 return bytes(result),changes
