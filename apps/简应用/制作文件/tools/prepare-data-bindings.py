"""Keep vendor Java classes, route only native library loading to imported data packs.

Original AARs remain unchanged. Method descriptors and bytecode are unchanged;
only the Methodref for System.loadLibrary(String) is redirected. Native binaries
are supplied exclusively by signed data ZIPs, never packaged in the host APK.
"""
import io, struct, zipfile, shutil
from pathlib import Path

ROOT=Path(__file__).resolve().parent.parent
OUT=ROOT/'third-party'/'data-bindings'
def patch_class(data, method):
    count=struct.unpack_from('>H',data,8)[0]; pos=10; cp={}; offsets={}; index=1
    while index<count:
        offsets[index]=pos; tag=data[pos];pos+=1
        if tag==1:
            length=struct.unpack_from('>H',data,pos)[0];pos+=2;cp[index]=(tag,data[pos:pos+length].decode('utf-8',errors='replace'));pos+=length
        elif tag in (7,8,16,19,20):cp[index]=(tag,struct.unpack_from('>H',data,pos)[0]);pos+=2
        elif tag in (9,10,11,12,17,18):cp[index]=(tag,*struct.unpack_from('>HH',data,pos));pos+=4
        elif tag in (3,4):cp[index]=(tag,);pos+=4
        elif tag in (5,6):cp[index]=(tag,);pos+=8;index+=1
        elif tag==15:cp[index]=(tag,);pos+=3
        else:raise ValueError(f'Unsupported class pool tag {tag}')
        index+=1
    refs=[]
    for n,value in cp.items():
        if value[0]!=10:continue
        owner=cp[cp[value[1]][1]][1]; nt=cp[value[2]]
        if owner=='java/lang/System' and cp[nt[1]][1]=='loadLibrary' and cp[nt[2]][1]=='(Ljava/lang/String;)V':refs.append(n)
    if not refs:return data,0
    extra=bytearray()
    def utf(text):
        raw=text.encode();return b'\x01'+struct.pack('>H',len(raw))+raw
    # class, name, descriptor and method name/type pair
    extra+=utf('cn/jianapp/ModuleRuntime')
    extra+=b'\x07'+struct.pack('>H',count)
    extra+=utf(method)
    extra+=utf('(Ljava/lang/String;)V')
    extra+=b'\x0c'+struct.pack('>HH',count+2,count+3)
    prefix=bytearray(data[:pos]);struct.pack_into('>H',prefix,8,count+5)
    for ref in refs:struct.pack_into('>HH',prefix,offsets[ref]+1,count+1,count+4)
    return bytes(prefix)+extra+data[pos:],len(refs)

def transform(source,dest,method):
    patched=0
    with zipfile.ZipFile(source) as original,zipfile.ZipFile(dest,'w',zipfile.ZIP_DEFLATED) as output:
        for entry in original.infolist():
            if entry.filename.startswith('jni/'):continue
            content=original.read(entry)
            if entry.filename=='classes.jar':
                buffer=io.BytesIO()
                with zipfile.ZipFile(io.BytesIO(content)) as jar,zipfile.ZipFile(buffer,'w',zipfile.ZIP_DEFLATED) as newjar:
                    for item in jar.infolist():
                        value=jar.read(item)
                        if item.filename.endswith('.class'):value,n=patch_class(value,method);patched+=n
                        newjar.writestr(item,value)
                content=buffer.getvalue()
            output.writestr(entry,content)
    return patched

def main():
    OUT.mkdir(parents=True,exist_ok=True)
    ffmpeg=ROOT/'third-party/ffmpeg/ffmpeg-kit-main-min-16kb-6.1.4.aar'
    print('ffmpeg native loader references:',transform(ffmpeg,OUT/'ffmpeg-data.aar','loadVideoLibrary'))
    for source in sorted((ROOT/'third-party/just-player/Player-0.197/app/libs').glob('lib-*.aar')):
        print(source.name,'loader references:',transform(source,OUT/source.name,'loadPlayerLibrary'))
    for source in OUT.glob('*.aar'):
        artifact=source.stem;version='1.0'
        local=ROOT/'third-party/maven/cn/jianapp/vendor'/artifact/version
        local.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(source,local/f'{artifact}-{version}.aar')
        (local/f'{artifact}-{version}.pom').write_text(f'<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion><groupId>cn.jianapp.vendor</groupId><artifactId>{artifact}</artifactId><version>{version}</version><packaging>aar</packaging><description>Native-loader binding for signed resource data packs; original AAR retained.</description></project>',encoding='utf-8')
if __name__=='__main__':main()
