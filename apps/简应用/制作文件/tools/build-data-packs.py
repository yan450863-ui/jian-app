"""Build resource-only signed ZIPs and an importable collection for the host."""
import argparse, hashlib, json, os, subprocess, zipfile, struct, re
from pathlib import Path

ROOT=Path(__file__).resolve().parent.parent
TITLES={'documents':'文档编辑','apk':'导出安装包','video':'视频转MP4','bili':'B站下载','pdf':'Word转PDF','player':'播放器'}
CORE_PACKS=list(TITLES)
TITLES['cloudshare']='网盘解析'
def dependencies(data):
    if data[:6]!=b'\x7fELF\x02\x01':raise ValueError('Expected a little-endian ELF64 library')
    phoff=struct.unpack_from('<Q',data,32)[0];ents,num=struct.unpack_from('<HH',data,54)
    loads=[];dynamic=None
    for i in range(num):
        t,flags,off,va,pa,filesz,memsz,align=struct.unpack_from('<IIQQQQQQ',data,phoff+i*ents)
        if t==1:loads.append((va,off,filesz))
        if t==2:dynamic=(off,filesz)
    if dynamic is None:return []
    strings=None;needed=[]
    for i in range(dynamic[0],sum(dynamic),16):
        tag,value=struct.unpack_from('<qQ',data,i)
        if tag==0:break
        if tag==1:needed.append(value)
        if tag==5:strings=value
    if strings is None:return []
    for va,off,size in loads:
        if va<=strings<va+size:strings=off+strings-va;break
    return [data[strings+i:data.index(b'\0',strings+i)].decode() for i in needed]
def files_under(directory,prefix):
    if directory.is_dir():
        for p in sorted(directory.rglob('*')):
            if p.is_file():yield prefix+p.relative_to(directory).as_posix(),p
def main():
    a=argparse.ArgumentParser();a.add_argument('--output',required=True);a.add_argument('--host-version',default=re.search(r"versionName\s+'([^']+)'",(ROOT/"app/build.gradle").read_text(encoding="utf-8-sig")).group(1));a.add_argument('--abi',default='arm64-v8a');a.add_argument('--debug',action='store_true');a.add_argument('--version');a.add_argument('--ids',nargs='*',default=CORE_PACKS);args=a.parse_args()
    versions=json.loads((ROOT/'module-data/versions.json').read_text(encoding='utf-8-sig'))
    out=Path(args.output);out.mkdir(parents=True,exist_ok=True)
    if args.debug:key=ROOT/'tools/android-user/debug.keystore';alias='androiddebugkey';password='android';key_password='android'
    else:
        props=dict(line.split('=',1) for line in (ROOT/'signing/signing.properties').read_text().splitlines() if '=' in line)
        key=ROOT/'signing/jianapp-release.jks';alias='jianapp';password=props['storePassword'];key_password=props['keyPassword']
    env=dict(os.environ,JIAN_PACK_STORE_PASS=password,JIAN_PACK_KEY_PASS=key_password)
    signer=ROOT/'tools/jdk/jdk-17.0.20.1+1/bin/jarsigner.exe'
    entries=[]
    for id in args.ids:
        if id not in TITLES:raise ValueError('Unsupported module '+id)
        values={}
        asset_dir=ROOT/f'module-{id}/src/main/assets' if id!='player' else ROOT/'module-player/src/restored/assets'
        if id=='cloudshare':asset_dir=ROOT/'module-data/cloudshare/assets'
        for name,p in files_under(asset_dir,'assets/'):
            if id=='pdf' and not (name.startswith('assets/unpack/') or name.startswith('assets/licenses/')):continue
            values[name]=p.read_bytes()
        if id=='pdf':
            for name,p in files_under(ROOT/f'app/src/main/jniLibs/{args.abi}',f'lib/{args.abi}/'):values[name]=p.read_bytes()
        if id in ('video','bili'):
            with zipfile.ZipFile(ROOT/'third-party/ffmpeg/ffmpeg-kit-main-min-16kb-6.1.4.aar') as aar:
                for name in aar.namelist():
                    if name.startswith(f'jni/{args.abi}/') and name.endswith('.so'):values['lib/'+name[4:]]=aar.read(name)
        if id=='cloudshare' and 'assets/providers.json' not in values:raise ValueError('Missing cloud share provider configuration')
        if not values:values['assets/config.json']=json.dumps({'feature':id,'format':1},separators=(',',':')).encode()
        abi=args.abi if any(n.startswith('lib/') for n in values) else ''
        deps={Path(n).name:dependencies(data) for n,data in values.items() if n.startswith('lib/')}
        config=versions[id]
        meta={'format':1,'id':id,'title':TITLES[id],'version':args.version or config['version'],'versionCode':config['versionCode'],'minHost':config['minHost'],'engineRevision':config.get('engineRevision',1),'abi':abi,'dependencies':deps,'bytes':0}
        for _ in range(10):
            raw=json.dumps(meta,ensure_ascii=False,separators=(',',':')).encode();size=sum(map(len,values.values()))+len(raw)
            if size==meta['bytes']:break
            meta['bytes']=size
        else:raise ValueError('Manifest size did not converge')
        values['module.json']=raw
        if abi and not any(n.startswith(f'lib/{abi}/') for n in values):raise ValueError('Missing native libraries')
        file=out/f'{TITLES[id]}_{meta["version"]}.zip'
        with zipfile.ZipFile(file,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as archive:
            for name,data in values.items():archive.writestr(name,data)
        result=subprocess.run([str(signer),'-keystore',str(key),'-storepass:env','JIAN_PACK_STORE_PASS','-keypass:env','JIAN_PACK_KEY_PASS','-sigalg','SHA256withRSA','-digestalg','SHA-256',str(file),alias],env=env,capture_output=True,text=True,encoding='utf-8',errors='replace')
        if result.returncode:raise RuntimeError('Data package signing failed: '+id+'\n'+result.stderr)
        entries.append(dict(meta,file=file.name,sha256=hashlib.sha256(file.read_bytes()).hexdigest(),archiveBytes=file.stat().st_size))
        print(id,meta['version'],f'{file.stat().st_size/1024/1024:.2f} MiB compressed')
    catalog={'format':1,'hostVersion':args.host_version,'modules':entries}
    (out/'模块清单.json').write_text(json.dumps(catalog,ensure_ascii=False,indent=2),encoding='utf-8')
    collection=out.parent/f'简应用_功能数据包_{args.host_version}.zip'
    with zipfile.ZipFile(collection,'w',zipfile.ZIP_STORED) as z:
        for item in entries:z.write(out/item['file'],'packs/'+item['file'])
        z.writestr('collection.json',json.dumps(catalog,ensure_ascii=False).encode())
    print('Collection:',collection)
if __name__=='__main__':main()
