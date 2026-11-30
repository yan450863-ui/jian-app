import upstream from '../../third-party/marktext-android/marktext-android-main/vite.config.ts';
import { fileURLToPath } from 'node:url';
const here=fileURLToPath(new URL('.',import.meta.url));

// This host has its own native outline and no heading-copy-link subscriber.
// Remove only that decorative IMG before the vendor source is compiled: hiding
// an IMG with CSS alone still attempts its data URI under img-src 'none'.
export function stripUnusedHeadingIcon(code,id){
 const path=id.split('?')[0].replaceAll('\\','/');
 if(!path.endsWith('/src/block/commonMark/headingCopyLink/index.ts'))return null;
 const asset=/^[ \t]*import formatLinkIcon from ['"][^'"\r\n]*\/assets\/icons\/format_link\/2\.png['"];[ \t]*\r?\n/m;
 const decoration=/^[ \t]*const img = document\.createElement\('img'\);\r?\n[ \t]*img\.classList\.add\('mu-icon-inner'\);\r?\n[ \t]*img\.setAttribute\('src', formatLinkIcon\);\r?\n[ \t]*img\.setAttribute\('alt', ''\);\r?\n[ \t]*this\.domNode!\.appendChild\(img\);/m;
 if(!asset.test(code)||!decoration.test(code))throw new Error('Muya heading decoration changed; review the offline CSP adapter before building.');
 return {code:code.replace(asset,'').replace(decoration,'        // Decorative image omitted by the offline host; CSP stays image-free.'),map:null};
}
const offlineHeadingIcon={name:'jianapp-offline-heading-icon',enforce:'pre',transform:stripUnusedHeadingIcon};
// font-src 'self' requires real same-origin files, including small KaTeX fonts.
// Returning undefined preserves Vite's normal policy for every other asset.
export function keepFontFiles(filePath){
 return /\.(?:woff2?|ttf|otf|eot)(?:$|[?#])/i.test(filePath)?false:undefined;
}
export default {...upstream,plugins:[...(upstream.plugins??[]),offlineHeadingIcon],root:here,base:'./',publicDir:false,resolve:{...upstream.resolve,alias:[{find:'@muyajs/core',replacement:fileURLToPath(new URL('../../third-party/marktext-android/marktext-android-main/node_modules/@muyajs/core/src/index.ts',import.meta.url))},...upstream.resolve.alias]},build:{outDir:fileURLToPath(new URL('../../module-documents/src/main/assets/editor',import.meta.url)),emptyOutDir:true,target:'chrome111',chunkSizeWarningLimit:1500,assetsInlineLimit:keepFontFiles}};
