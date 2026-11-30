// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;
import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.*;
import java.util.*;

public final class PdfModule implements ModuleContribution {
    public static final String CONVERT="document.pdf";
    public String id(){return "pdf";}
    public void initialize(Context context,ModuleHost host){PdfTasks.get(context).configure(host);}
    public static Capability capability(Context context){boolean available=PdfTasks.get(context).ready()&&ModuleDataStore.installed(context,"pdf")&&!ModuleRuntime.needsRestart("pdf");
        return new Capability(CONVERT,"pdf",ModuleDataStore.metadata(context,"pdf").optLong("versionCode",0),1,1,available,available?"":"PDF模块恢复中或更新后需要重启。",List.of("content"),List.of("application/msword","application/vnd.openxmlformats-officedocument.wordprocessingml.document","application/octet-stream"),true,
            new CapabilitySpec(CONVERT,"Word转PDF","离线转换已授权DOC/DOCX到新的PDF，最大100MiB，来源不改动；不接受密码文档。",CapabilitySpec.Completion.BACKGROUND_RESULT,List.of(CapabilitySpec.Effect.READ_INPUT,CapabilitySpec.Effect.CREATE_OUTPUT),ParameterSpec.choice("format","输入实际Word格式",true,List.of("doc","docx"))));}
    public void register(Activity activity,CapabilityRegistry registry){if(!ModuleDataStore.installed(activity,"pdf"))return;PdfTasks tasks=PdfTasks.get(activity);
        registry.register(capability(activity),new CapabilityHandler(){public TaskUpdate start(String id,Request r){return tasks.start(id,r);}public TaskUpdate status(TaskSnapshot r){return tasks.status(r.taskId);}public TaskUpdate cancel(TaskSnapshot r){tasks.cancel(r.taskId);return tasks.status(r.taskId);}});
    }
}
