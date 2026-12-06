"""Smoke-test the development bundle (I1 foundation or current source/flow acceptance) in an isolated path, with no external Java configuration.
Usage: python3 tools/verify_macos_foundation.py '.../Pokecom PB Atelier.app' --output /tmp/result.json
This does not test real keyboard events, notarization, the minimum OS, or PB compatibility.
"""
from pathlib import Path
import argparse,json,os,plistlib,shutil,subprocess,tempfile
p=argparse.ArgumentParser();p.add_argument('app',type=Path);p.add_argument('--output',type=Path,required=True);p.add_argument('--check', choices=['foundation','source'], default='foundation')
p.add_argument('--instruction-delay', type=int, help='Seed an isolated settings file and check the restored delay')
args=p.parse_args()
if args.instruction_delay is not None and (args.check != 'source' or not 1 <= args.instruction_delay <= 10000):
    p.error('--instruction-delay requires --check source and a value from 1 to 10000')
source=args.app.resolve()
info=plistlib.loads((source/'Contents/Info.plist').read_bytes())
assert info['CFBundleIdentifier']=='org.digihori.pb.atelier.foundation','Unexpected bundle'
report={'bundleId':info['CFBundleIdentifier'],'minimumOs':info.get('LSMinimumSystemVersion'),'packagingVersion':info.get('CFBundleShortVersionString')}
with tempfile.TemporaryDirectory(prefix='PB Atelier 基盤 ') as temp:
    temp=Path(temp).resolve();app=temp/'日本語 path'/source.name;app.parent.mkdir()
    shutil.copytree(source,app,symlinks=True)
    env=os.environ.copy()
    for name in ['JAVA_HOME','JDK_HOME','CLASSPATH','JAVA_TOOL_OPTIONS','_JAVA_OPTIONS','JDK_JAVA_OPTIONS']:env.pop(name,None)
    env['PATH']='/usr/bin:/bin';home=temp/'home';home.mkdir();env['JAVA_TOOL_OPTIONS']=f'-Duser.home="{home}"'
    if args.instruction_delay is not None:
        settings = home / '.pokecom-pb-atelier' / 'settings.properties'
        settings.parent.mkdir()
        settings.write_text(f'instructionDelayMillis={args.instruction_delay}\n', encoding='utf-8')
    run=subprocess.run([str(app/'Contents/MacOS'/info['CFBundleExecutable']),'--'+args.check+'-check'],cwd=temp,env=env,capture_output=True,text=True,timeout=45)
    prefix='PB_'+args.check.upper()+'_CHECK '
    lines=[line.removeprefix(prefix) for line in run.stdout.splitlines() if line.startswith(prefix)]
    result=json.loads(lines[-1]) if lines else {'passed':False,'error':'No self-check result'}
    report['exitCode']=run.returncode
    runtime=Path(result.get('javaHome','/missing'))
    report['bundledRuntimeUsed']=runtime.resolve()==(app/'Contents/runtime/Contents/Home').resolve()
    result['javaHome']=str(runtime).replace(str(app),'$APP')
    report['run']=result
    signature=subprocess.run(['/usr/bin/codesign','--verify','--deep','--strict',str(app)],capture_output=True,text=True,timeout=30)
    report['signatureExitCode']=signature.returncode
    report['console']=(run.stdout+run.stderr+signature.stdout+signature.stderr).replace(str(app),'$APP').replace(str(temp),'$TEST_DIR').replace(str(Path.home()),'$HOME')
report['passed']=run.returncode==0 and result.get('passed') is True and report['bundledRuntimeUsed'] and signature.returncode==0 and report['minimumOs']=='13.0'
if args.instruction_delay is not None:
    report['expectedStartupInstructionDelayMillis'] = args.instruction_delay
    report['passed'] = report['passed'] and result.get('startupInstructionDelayMillis') == args.instruction_delay
args.output.parent.mkdir(parents=True,exist_ok=True);args.output.write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
print(json.dumps({'passed':report['passed'],'run':report['run']},ensure_ascii=False))
raise SystemExit(0 if report['passed'] else 1)
