import sys,struct,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from patch import patch_native_paths,patch_smali_paths,canonical_smali

def fixture():
 names=b'\0.text\0.rodata\0.shstrtab\0'
 text=b'/sdcard/amapauto9/\0com/autonavi/amapauto/jni/Class\0'
 rodata=b'/sdcard/amapauto9/UserData/\0/data/data/com.autonavi.amapauto/lib/\0com/autonavi/amapauto/jni/Class\0'
 sections=[(0,0,0,b''),(1,1,6,text),(7,1,2,rodata),(15,3,0,names)]
 data=bytearray(64+64*len(sections));cursor=len(data)
 for i,(name,typ,flags,payload) in enumerate(sections):
  struct.pack_into('<IIQQQQIIQQ',data,64+i*64,name,typ,flags,0,cursor,len(payload),0,0,1,0);data.extend(payload);cursor+=len(payload)
 struct.pack_into('<16sHHIQQQIHHHHHH',data,0,b'\x7fELF\x02\x01\x01'+b'\0'*9,3,183,1,0,0,64,0,64,0,0,64,len(sections),3)
 return bytes(data),text,rodata

class NativePathsTest(unittest.TestCase):
 def test_utf16_paths_and_external_private_identity_are_relocated(self):
  before,_,_=fixture();wide='/sdcard/amapauto9/\0'.encode('utf-16le');external=b'/Android/data/com.autonavi.amapauto/files/\0'
  data=bytearray(before);offset=len(data);payload=wide+external;data.extend(payload)
  struct.pack_into('<IIQQQQIIQQ',data,64+2*64,7,1,2,0,offset,len(payload),0,0,1,0)
  result,changes=patch_native_paths(bytes(data))
  self.assertIn('/sdcard/amapui095/\0'.encode('utf-16le'),result)
  self.assertIn(b'/Android/data/com.autonavi.amapui95/files/',result)
  self.assertEqual(2,len(changes))
 def test_canonicalization_accepts_only_semantically_zero_static_fields(self):
  text='.field public static a:Z = false\n.field public static b:I = 0x0\n.field public static c:J = 0x0L\n.field public static d:Ljava/lang/String; = null\n.field public static e:Z = true\n.field public f:Z = false\nconst/4 v0, 0x0'
  canonical=canonical_smali(text)
  self.assertEqual('.field public static a:Z\n.field public static b:I\n.field public static c:J\n.field public static d:Ljava/lang/String;\n.field public static e:Z = true\n.field public f:Z = false\nconst/4 v0, 0x0',canonical)
  self.assertNotEqual(canonical_smali(text),canonical_smali(text.replace('const/4 v0, 0x0','const/4 v0, 0x1')))
 def test_diagnostic_log_directory_is_also_isolated(self):
  self.assertEqual('const-string v0, "amapui095log"',patch_smali_paths('const-string v0, "amapautolog"'))
 def test_rodata_in_executable_load_remains_separate_from_code(self):
  before,text,_=fixture();data=bytearray(before);phoff=len(data)
  data.extend(struct.pack('<IIQQQQQQ',1,5,0,0,0,len(before),len(before),1))
  struct.pack_into('<Q',data,32,phoff);struct.pack_into('<HH',data,54,56,1)
  result,changes=patch_native_paths(bytes(data))
  self.assertIn(text,result)
  self.assertIn(b'/sdcard/amapui095/UserData/',result)
  self.assertEqual(2,len(changes))
 def test_load_headers_isolate_data_when_section_table_is_absent(self):
  code=b'amapauto9\0';payload=b'/sdcard/amapauto9/\0';data=bytearray(64+112);code_offset=len(data);data.extend(code);data_offset=len(data);data.extend(payload)
  struct.pack_into('<16sHHIQQQIHHHHHH',data,0,b'\x7fELF\x02\x01\x01'+b'\0'*9,3,183,1,0,64,0,0,64,56,2,64,0,0)
  struct.pack_into('<IIQQQQQQ',data,64,1,5,code_offset,0,0,len(code),len(code),1)
  struct.pack_into('<IIQQQQQQ',data,120,1,6,data_offset,0,0,len(payload),len(payload),1)
  try:result,changes=patch_native_paths(bytes(data))
  except ValueError:self.fail('Valid ELF LOAD layout rejected because it lacks section metadata')
  self.assertEqual(code,result[code_offset:code_offset+len(code)])
  self.assertIn(b'/sdcard/amapui095/',result);self.assertEqual(1,len(changes))
 def test_encoded_static_root_and_runtime_root_are_consistent(self):
  text='.field public static a:Ljava/lang/String; = "amapauto9"\nconst-string v0, "/sdcard/amapauto9/UserData"\nconst-string v1, "Lcom/autonavi/amapauto/jni/Class;"'
  result=patch_smali_paths(text)
  self.assertIn('a:Ljava/lang/String; = "amapui095"',result)
  self.assertIn('"/sdcard/amapui095/UserData"',result)
  self.assertIn('"Lcom/autonavi/amapauto/jni/Class;"',result)
 def test_relocates_data_paths_without_touching_code_or_java_names(self):
  before,text,rodata=fixture();after,changes=patch_native_paths(before)
  self.assertEqual(len(before),len(after));self.assertIn(text,after)
  self.assertIn(b'/sdcard/amapui095/UserData/\0/data/data/com.autonavi.amapui95/lib/',after)
  self.assertIn(b'com/autonavi/amapauto/jni/Class',after)
  self.assertEqual(2,len(changes))
 def test_missing_elf_layout_is_rejected(self):
  with self.assertRaises(ValueError):patch_native_paths(b'not an ELF')
 def test_untargeted_strings_remain_byte_identical(self):
  before,_,_=fixture();before=before.replace(b'amapauto9',b'untouched').replace(b'/data/data/com.autonavi.amapauto',b'/data/data/com.autonavi.amapxxxx')
  after,changes=patch_native_paths(before);self.assertEqual(before,after);self.assertEqual([],changes)

if __name__=='__main__':unittest.main()
