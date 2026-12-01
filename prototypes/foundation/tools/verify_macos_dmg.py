"""Verify/mount a probe DMG read-only, then run the included bundle verification.
Usage: python3 tools/verify_macos_dmg.py file.dmg --output report.json
"""
from pathlib import Path
import argparse,hashlib,json,subprocess,sys,tempfile
p=argparse.ArgumentParser();p.add_argument('dmg',type=Path);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
dmg=a.dmg.resolve();report={'file':dmg.name,'bytes':dmg.stat().st_size,'sha256':hashlib.sha256(dmg.read_bytes()).hexdigest()}
verified=subprocess.run(['/usr/bin/hdiutil','verify',str(dmg)],capture_output=True,text=True,timeout=60)
report['imageVerification']={'exitCode':verified.returncode,'output':(verified.stdout+verified.stderr).replace(str(dmg),'$DMG')}
assert verified.returncode==0,report['imageVerification']
with tempfile.TemporaryDirectory(prefix='pb-dmg-mount-') as temp:
 mount=Path(temp)/'volume';mount.mkdir()
 subprocess.run(['/usr/bin/hdiutil','attach','-readonly','-nobrowse','-noautoopen','-mountpoint',str(mount),str(dmg)],check=True,capture_output=True,text=True,timeout=60)
 try:
  report['contents']=sorted(p.name for p in mount.iterdir())
  app=mount/'PBSessionProbe.app';assert app.is_dir()
  result=Path(temp)/'app-report.json'
  child=subprocess.run([sys.executable,str(Path(__file__).with_name('verify_macos_distribution.py')),str(app),'--output',str(result)],capture_output=True,text=True,timeout=90)
  report['bundleVerification']=json.loads(result.read_text())
  report['passed']=child.returncode==0 and report['bundleVerification']['passed']
 finally:
  subprocess.run(['/usr/bin/hdiutil','detach',str(mount)],check=True,capture_output=True,text=True,timeout=30)
a.output.parent.mkdir(parents=True,exist_ok=True);a.output.write_text(json.dumps(report,indent=2,ensure_ascii=False)+'\n')
print(json.dumps({'file':dmg.name,'passed':report['passed'],'bytes':report['bytes'],'sha256':report['sha256']}))
raise SystemExit(0 if report['passed'] else 1)
