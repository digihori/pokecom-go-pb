"""Run the probe bundle with its embedded JBR from an isolated Unicode/space path.
Usage: python3 tools/verify_macos_distribution.py /path/to/PBSessionProbe.app --output report.json
Only its own child process is terminated on timeout. No Gatekeeper settings are changed.
"""
from pathlib import Path
import argparse,json,os,plistlib,shutil,subprocess,tempfile
parser=argparse.ArgumentParser();parser.add_argument('app',type=Path);parser.add_argument('--output',type=Path,required=True);a=parser.parse_args()
source=a.app.resolve()
info=plistlib.loads((source/'Contents/Info.plist').read_bytes())
assert info['CFBundleIdentifier']=='org.digihori.pb.sessionprobe.desktop','Not the technical probe bundle'
report={'bundle':source.name,'bundleId':info['CFBundleIdentifier'],'minimumSystemVersion':info.get('LSMinimumSystemVersion'),'version':info['CFBundleShortVersionString']}
with tempfile.TemporaryDirectory(prefix='PB Mac 配布検証 ') as temp:
 app=Path(temp)/'日本語 フォルダ'/source.name;app.parent.mkdir();shutil.copytree(source,app,symlinks=True)
 env=os.environ.copy()
 for name in ['JAVA_HOME','JDK_HOME','CLASSPATH','JAVA_TOOL_OPTIONS','_JAVA_OPTIONS','JDK_JAVA_OPTIONS']:env.pop(name,None)
 env['PATH']='/usr/bin:/bin'
 home=Path(temp)/'home';home.mkdir();env['JAVA_TOOL_OPTIONS']=f'-Duser.home="{home}"'
 child=subprocess.run([str(app/'Contents/MacOS/PBSessionProbe'),'--distribution-probe'],cwd=temp,env=env,capture_output=True,text=True,timeout=45)
 stdout=child.stdout+child.stderr
 lines=[s.removeprefix('PB_MAC_DISTRIBUTION ') for s in stdout.splitlines() if s.startswith('PB_MAC_DISTRIBUTION ')]
 report['exitCode']=child.returncode
 report['run']=json.loads(lines[-1]) if lines else {'passed':False,'error':'No distribution report'}
 runtime=Path(report['run'].get('javaHome','/missing'))
 report['embeddedRuntimeUsed']=runtime.resolve()==(app/'Contents/runtime/Contents/Home').resolve()
 report['unicodeAndSpacesPath']=True
 # Do not preserve transient absolute paths or host home paths in publishable results.
 report['run']['javaHome']=str(runtime).replace(str(app.resolve()),'$APP').replace(str(app),'$APP')
 report['console']=stdout.replace(str(app.resolve()),'$APP').replace(str(app),'$APP').replace(str(Path(temp).resolve()),'$TEST_DIR').replace(temp,'$TEST_DIR').replace(str(Path.home()),'$HOME')
 for key,cmd in [('file',['/usr/bin/file',str(app/'Contents/MacOS/PBSessionProbe')]),('signature',['/usr/bin/codesign','--verify','--deep','--strict',str(app)]),('signatureDetails',['/usr/bin/codesign','-dv','--verbose=2',str(app)]),('gatekeeper',['/usr/sbin/spctl','--assess','--type','execute','--verbose=2',str(app)])]:
  p=subprocess.run(cmd,capture_output=True,text=True,timeout=30)
  report[key]={'exitCode':p.returncode,'output':(p.stdout+p.stderr).replace(str(app.resolve()),'$APP').replace(str(app),'$APP').replace(str(Path(temp).resolve()),'$TEST_DIR').replace(temp,'$TEST_DIR').replace(str(Path.home()),'$HOME')}
report['passed']=report['exitCode']==0 and report['run'].get('passed') is True and report['embeddedRuntimeUsed'] and report['minimumSystemVersion']=='13.0' and report['signature']['exitCode']==0
# Gatekeeper acceptance is separately recorded; local technical probes are not release-signed/notarized.
a.output.parent.mkdir(parents=True,exist_ok=True);a.output.write_text(json.dumps(report,indent=2,ensure_ascii=False)+'\n')
print(json.dumps({'passed':report['passed'],'runtime':report['run'],'gatekeeperExitCode':report['gatekeeper']['exitCode']},ensure_ascii=False))
raise SystemExit(0 if report['passed'] else 1)
