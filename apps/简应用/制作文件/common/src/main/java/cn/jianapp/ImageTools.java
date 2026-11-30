package cn.jianapp;
import android.content.Context;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import java.io.*;

final class ImageTools {
    static Bitmap read(Context c,Uri uri)throws IOException{
        Bitmap b;
        if(Build.VERSION.SDK_INT>=28){
            b=ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(),uri),(d,info,src)->{
                int w=info.getSize().getWidth(),h=info.getSize().getHeight();if((long)w*h>120000000)throw new IllegalArgumentException("图片尺寸过大");
                float scale=Math.min(1f,Math.min(2400f/Math.max(w,h),(float)Math.sqrt(4000000.0/((long)w*h))));
                d.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        }else{
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;try(InputStream in=c.getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}
            if(o.outWidth<=0||o.outHeight<=0||(long)o.outWidth*o.outHeight>120000000)throw new IOException("无法读取图片或图片过大");
            o.inSampleSize=1;while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>2400||(long)(o.outWidth/o.inSampleSize)*(o.outHeight/o.inSampleSize)>4000000)o.inSampleSize*=2;
            o.inJustDecodeBounds=false;o.inPreferredConfig=Bitmap.Config.ARGB_8888;try(InputStream in=c.getContentResolver().openInputStream(uri)){b=BitmapFactory.decodeStream(in,null,o);}if(b==null)throw new IOException("图片格式不支持");
            int rotation=0;boolean flip=false;try(InputStream in=c.getContentResolver().openInputStream(uri)){ExifInterface ex=new ExifInterface(in);int v=ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,1);switch(v){case 2:flip=true;break;case 3:rotation=180;break;case 4:rotation=180;flip=true;break;case 5:rotation=90;flip=true;break;case 6:rotation=90;break;case 7:rotation=270;flip=true;break;case 8:rotation=270;}}
            catch(IOException ignored){}if(rotation!=0||flip){Matrix m=new Matrix();m.postRotate(rotation);if(flip)m.postScale(-1,1);Bitmap fixed=Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),m,true);if(fixed!=b)b.recycle();b=fixed;}
        }
        Bitmap white=Bitmap.createBitmap(b.getWidth(),b.getHeight(),Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(white);canvas.drawColor(Color.WHITE);canvas.drawBitmap(b,0,0,null);b.recycle();return white;
    }
    static Bitmap rotate(Bitmap b){Matrix m=new Matrix();m.postRotate(90);return Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),m,true);}
}
