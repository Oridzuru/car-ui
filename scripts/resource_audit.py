from pathlib import Path
import json,xml.etree.ElementTree as E
from PIL import Image
from release import OUTPUT
from project import BASELINE,BUILD,digest,require_baseline
from release import APK_NAME
require_baseline()
before=BASELINE/'resources'
after=BUILD/'verify-apk'
if not (after/'verified.sha256').exists() or (after/'verified.sha256').read_text().strip()!=digest(OUTPUT/APK_NAME):raise RuntimeError('Run verify.py for this exact APK before resource audit')
def canonical(element):
 def value(s):return '|'.join(sorted(s.split('|'))) if '|' in s else s
 children=[canonical(c) for c in element]
 if element.tag=='attr' and all(c.tag in ('enum','flag') for c in element):children.sort()
 return (element.tag,tuple(sorted((k,value(v)) for k,v in element.attrib.items())),(element.text or '').strip(),tuple(children))
# Startup notice and About drop the official-account and reward images; widget_byd_song switches to Destroyer 05. The resource IDs stay.
expected_changes={'res/layout/dialog_usage_notice.xml','res/layout/dialog_settings.xml','res/drawable-nodpi/offical_account.jpg','res/drawable-nodpi/ic_reward_qrcode.png','res/drawable-nodpi/widget_byd_song.png'}
report={'checked':0,'byte_identical':0,'pixel_identical':0,'xml_semantic_identical':0,'intentional_changes':[],'unexpected_changes':[]}
for p in sorted((before/'res').rglob('*')):
 if not p.is_file():continue
 report['checked']+=1;relative=str(p.relative_to(before));q=after/p.relative_to(before)
 if not q.exists():
  (report['intentional_changes'] if relative in expected_changes else report['unexpected_changes']).append(relative);continue
 if p.read_bytes()==q.read_bytes():report['byte_identical']+=1;continue
 if relative in expected_changes:report['intentional_changes'].append(relative);continue
 if p.suffix=='.png':
  a=Image.open(p).convert('RGBA');b=Image.open(q).convert('RGBA')
  if a.size==b.size and a.tobytes()==b.tobytes():report['pixel_identical']+=1;continue
 if p.suffix=='.xml' and canonical(E.parse(p).getroot())==canonical(E.parse(q).getroot()):report['xml_semantic_identical']+=1;continue
 report['unexpected_changes'].append(relative)
report['intentional_changes']=sorted(report['intentional_changes'])
report['application_declarations_identical']=canonical(E.parse(before/'AndroidManifest.xml').getroot().find('application'))==canonical(E.parse(after/'AndroidManifest.xml').getroot().find('application'))
(OUTPUT/'resource-audit.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(report,ensure_ascii=False))
if report['unexpected_changes'] or set(report['intentional_changes'])!=expected_changes or not report['application_declarations_identical']:
 raise RuntimeError('Original resource audit failed')
