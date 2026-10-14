"""Release validation predicates shared with negative regression tests."""
import re

def require_checks(results,names):
 failed=[name for name in names if results.get(name) is not True]
 if failed:raise RuntimeError('Release validation failed: '+', '.join(failed))

def class_index(root):
 # Apktool suffixes filenames on case-insensitive filesystems. Unicode class names
 # can swap those suffixes between decodes, so the DEX descriptor is the identity.
 result={}
 for path in root.rglob('*.smali'):
  match=re.search(r'(?m)^\.class (?:[^\n]* )?(L[^;\n]+;)$',path.read_text())
  if not match:raise RuntimeError('Missing class descriptor: '+str(path))
  descriptor=match[1]
  if descriptor in result:raise RuntimeError('Duplicate class descriptor: '+descriptor)
  result[descriptor]=path
 return result

def original_classes_retained(baseline,rebuilt):
 original=class_index(baseline);after=class_index(rebuilt)
 return bool(original) and original.keys()<=after.keys()

def changed_classes(baseline,rebuilt,normalize):
 original=class_index(baseline);after=class_index(rebuilt)
 changed=original.keys()^after.keys()
 changed|={name for name in original.keys()&after.keys() if normalize(original[name])!=normalize(after[name])}
 return sorted(name[1:-1]+'.smali' for name in changed)

def expected_dex_members(original_names,rebuilt_names):
 dex=lambda names:{name for name in names if re.fullmatch(r'classes\d*\.dex',name)}
 original=dex(original_names)
 return original=={'classes.dex'} and dex(rebuilt_names)=={'classes.dex','classes2.dex'}
