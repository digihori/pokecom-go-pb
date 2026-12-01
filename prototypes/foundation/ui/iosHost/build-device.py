"""Build/sign a probe using an EXISTING development profile for the supplied device.
Does not create profiles, register devices, or change account/security settings.
All device/profile details stay under ignored build/.
"""
from pathlib import Path
import argparse, datetime, hashlib, json, plistlib, re, shutil, subprocess
p=argparse.ArgumentParser();p.add_argument('--device',required=True);args=p.parse_args()
root=Path(__file__).resolve().parents[2]
out=root/'ui/build/deviceHost';out.mkdir(parents=True,exist_ok=True)
subprocess.run(['xcrun','devicectl','device','info','details','--device',args.device,'--json-output',str(out/'device.json')],check=True,stdout=subprocess.DEVNULL)
device=json.loads((out/'device.json').read_text())['result']
assert device['deviceProperties']['developerModeStatus']=='enabled', 'Developer mode must already be enabled'
udid=device['hardwareProperties']['udid']
identities=subprocess.check_output(['security','find-identity','-v','-p','codesigning'],text=True)
valid=set(re.findall(r'\b[0-9A-F]{40}\b',identities))
profile=None;identity=None
for directory in [Path.home()/'Library/Developer/Xcode/UserData/Provisioning Profiles',Path.home()/'Library/MobileDevice/Provisioning Profiles']:
    if not directory.exists(): continue
    for candidate in directory.glob('*.mobileprovision'):
        result=subprocess.run(['security','cms','-D','-i',str(candidate)],capture_output=True)
        if result.returncode: continue
        data=plistlib.loads(result.stdout);ent=data.get('Entitlements',{})
        if not ent.get('get-task-allow') or not ent.get('application-identifier','').endswith('.*'): continue
        if udid not in data.get('ProvisionedDevices',[]): continue
        if data['ExpirationDate'] <= datetime.datetime.now(datetime.timezone.utc).replace(tzinfo=None): continue
        matching=[hashlib.sha1(c).hexdigest().upper() for c in data.get('DeveloperCertificates',[]) if hashlib.sha1(c).hexdigest().upper() in valid]
        if matching: profile=(candidate,data);identity=matching[0];break
    if profile: break
assert profile and identity, 'No existing compatible development profile and identity; no account changes attempted'
app=out/'PBSessionProbe.app';app.mkdir(exist_ok=True)
info=plistlib.loads((root/'ui/iosHost/Info.plist').read_bytes())
info['CFBundleSupportedPlatforms']=['iPhoneOS'];info['UIDeviceFamily']=[1,2]
(app/'Info.plist').write_bytes(plistlib.dumps(info))
framework=root/'ui/build/bin/iosArm64/releaseFramework'
sdk=subprocess.check_output(['xcrun','--sdk','iphoneos','--show-sdk-path'],text=True).strip()
subprocess.run(['xcrun','swiftc','-parse-as-library','-O','-sdk',sdk,'-target','arm64-apple-ios18.5','-F',str(framework),'-framework','SessionUIProbe','-framework','UIKit','-framework','Metal','-framework','CoreText','-framework','CoreGraphics','-framework','QuartzCore','-lc++',str(root/'ui/iosHost/AppDelegate.swift'),'-o',str(app/'PBSessionProbe')],check=True)
shutil.copy2(profile[0],app/'embedded.mobileprovision')
e=profile[1]['Entitlements'];app_id=e['application-identifier'][:-1]+info['CFBundleIdentifier']
entitlements={'application-identifier':app_id,'com.apple.developer.team-identifier':e['com.apple.developer.team-identifier'],'get-task-allow':True}
(out/'entitlements.plist').write_bytes(plistlib.dumps(entitlements))
subprocess.run(['codesign','--force','--sign',identity,'--entitlements',str(out/'entitlements.plist'),'--timestamp=none',str(app)],check=True)
subprocess.run(['codesign','--verify','--strict',str(app)],check=True)
print('Built Release host with existing development signing; no profiles or devices registered')
print(app)
