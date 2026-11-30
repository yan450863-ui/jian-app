import{n as e}from"./chunk-Y2CYZVJY-DsF7k-Jl.js";import{c as t,d as n,f as r,i,l as a,n as o,o as s,s as c,t as l,u}from"./src-B3PF_Jeg.js";import{H as d,K as f,U as p,a as m,c as h,s as g,v as _,w as v,x as y,y as b}from"./chunk-DU6HZSFF-KdzENzjc.js";import{t as x}from"./linear-COFH0ZAL.js";import{A as S,C,D as w,N as T,R as E,T as D,_ as O,b as k,f as ee,g as A,h as j,k as te,m as ne,n as re,r as ie,v as ae,y as oe,z as se}from"./time-BJ-kSc1b.js";import{g as ce}from"./chunk-75Z2AOVW-BLZz3461.js";import{t as le}from"./dist--DW-ydA5.js";function ue(e){return e}var M=1,N=2,de=3,fe=4,pe=1e-6;function me(e){return`translate(`+e+`,0)`}function he(e){return`translate(0,`+e+`)`}function ge(e){return t=>+e(t)}function _e(e,t){return t=Math.max(0,e.bandwidth()-t*2)/2,e.round()&&(t=Math.round(t)),n=>+e(n)+t}function ve(){return!this.__axis}function ye(e,t){var n=[],r=null,i=null,a=6,o=6,s=3,c=typeof window<`u`&&window.devicePixelRatio>1?0:.5,l=e===M||e===fe?-1:1,u=e===fe||e===N?`x`:`y`,d=e===M||e===de?me:he;function f(f){var p=r??(t.ticks?t.ticks.apply(t,n):t.domain()),m=i??(t.tickFormat?t.tickFormat.apply(t,n):ue),h=Math.max(a,0)+s,g=t.range(),_=+g[0]+c,v=+g[g.length-1]+c,y=(t.bandwidth?_e:ge)(t.copy(),c),b=f.selection?f.selection():f,x=b.selectAll(`.domain`).data([null]),S=b.selectAll(`.tick`).data(p,t).order(),C=S.exit(),w=S.enter().append(`g`).attr(`class`,`tick`),T=S.select(`line`),E=S.select(`text`);x=x.merge(x.enter().insert(`path`,`.tick`).attr(`class`,`domain`).attr(`stroke`,`currentColor`)),S=S.merge(w),T=T.merge(w.append(`line`).attr(`stroke`,`currentColor`).attr(u+`2`,l*a)),E=E.merge(w.append(`text`).attr(`fill`,`currentColor`).attr(u,l*h).attr(`dy`,e===M?`0em`:e===de?`0.71em`:`0.32em`)),f!==b&&(x=x.transition(f),S=S.transition(f),T=T.transition(f),E=E.transition(f),C=C.transition(f).attr(`opacity`,pe).attr(`transform`,function(e){return isFinite(e=y(e))?d(e+c):this.getAttribute(`transform`)}),w.attr(`opacity`,pe).attr(`transform`,function(e){var t=this.parentNode.__axis;return d((t&&isFinite(t=t(e))?t:y(e))+c)})),C.remove(),x.attr(`d`,e===fe||e===N?o?`M`+l*o+`,`+_+`H`+c+`V`+v+`H`+l*o:`M`+c+`,`+_+`V`+v:o?`M`+_+`,`+l*o+`V`+c+`H`+v+`V`+l*o:`M`+_+`,`+c+`H`+v),S.attr(`opacity`,1).attr(`transform`,function(e){return d(y(e)+c)}),T.attr(u+`2`,l*a),E.attr(u,l*h).text(m),b.filter(ve).attr(`fill`,`none`).attr(`font-size`,10).attr(`font-family`,`sans-serif`).attr(`text-anchor`,e===N?`start`:e===fe?`end`:`middle`),b.each(function(){this.__axis=y})}return f.scale=function(e){return arguments.length?(t=e,f):t},f.ticks=function(){return n=Array.from(arguments),f},f.tickArguments=function(e){return arguments.length?(n=e==null?[]:Array.from(e),f):n.slice()},f.tickValues=function(e){return arguments.length?(r=e==null?null:Array.from(e),f):r&&r.slice()},f.tickFormat=function(e){return arguments.length?(i=e,f):i},f.tickSize=function(e){return arguments.length?(a=o=+e,f):a},f.tickSizeInner=function(e){return arguments.length?(a=+e,f):a},f.tickSizeOuter=function(e){return arguments.length?(o=+e,f):o},f.tickPadding=function(e){return arguments.length?(s=+e,f):s},f.offset=function(e){return arguments.length?(c=+e,f):c},f}function be(e){return ye(M,e)}function xe(e){return ye(de,e)}var Se=le(),Ce=`isoweek`,we=(function(e,t,i){var a=function(e,t){var n=(t?i.utc:i)().year(e).startOf(r),a=4-n.isoWeekday();return n.isoWeekday()>4&&(a+=7),n.add(a,`day`)},o=function(e){return e.add(4-e.isoWeekday(),`day`)},s=t.prototype;s.isoWeekYear=function(){return o(this).year()},s.isoWeek=function(e){if(!this.$utils().u(e))return this.add((e-this.isoWeek())*7,`day`);var t=o(this),r=a(this.isoWeekYear(),this.$u);return t.diff(r,n)+1},s.isoWeekday=function(e){return this.$utils().u(e)?this.day()||7:this.day(this.day()%7?e:e-7)};var c=s.startOf;s.startOf=function(e,t){var n=this.$utils(),r=n.u(t)?!0:t;return n.p(e)===Ce?r?this.date(this.date()-(this.isoWeekday()-1)).startOf(`day`):this.date(this.date()-1-(this.isoWeekday()-1)+7).endOf(`day`):c.bind(this)(e,t)}}),Te=function(e){return e.replace(/(\[[^\]]+])|(MMMM|MM|DD|dddd)/g,function(e,t,n){return t||n.slice(1)})},Ee={LTS:`h:mm:ss A`,LT:`h:mm A`,L:`MM/DD/YYYY`,LL:`MMMM D, YYYY`,LLL:`MMMM D, YYYY h:mm A`,LLLL:`dddd, MMMM D, YYYY h:mm A`},De=function(e,t){return e.replace(/(\[[^\]]+])|(LTS?|l{1,4}|L{1,4})/g,function(e,n,r){var i=r&&r.toUpperCase();return n||t[r]||Ee[r]||Te(t[i])})},Oe=/(\[[^[]*\])|([-_:/.,()\s]+)|(A|a|Q|YYYY|YY?|ww?|MM?M?M?|Do|DD?|hh?|HH?|mm?|ss?|S{1,3}|z|ZZ?)/g,ke=/\d/,P=/\d\d/,Ae=/\d{3}/,je=/\d{4}/,F=/\d\d?/,Me=/[+-]?\d+/,Ne=/[+-]\d\d:?(\d\d)?|Z/,I=/\d*[^-_:/,()\s\d]+/,L={},Pe=function(e){return e=+e,e+(e>68?1900:2e3)};function Fe(e){if(!e||e===`Z`)return 0;var t=e.match(/([+-]|\d\d)/g),n=+(t[1]*60)+(+t[2]||0);return n===0?0:t[0]===`+`?-n:n}var R=function(e){return function(t){this[e]=+t}},Ie=[Ne,function(e){var t=this.zone||={};t.offset=Fe(e)}],Le=function(e){var t=L[e];return t&&(t.indexOf?t:t.s.concat(t.f))},Re=function(e,t){var n,r=L.meridiem;if(!r)n=e===(t?`pm`:`PM`);else for(var i=1;i<=24;i+=1)if(e.indexOf(r(i,0,t))>-1){n=i>12;break}return n},ze={A:[I,function(e){this.afternoon=Re(e,!1)}],a:[I,function(e){this.afternoon=Re(e,!0)}],Q:[ke,function(e){this.month=(e-1)*3+1}],S:[ke,function(e){this.milliseconds=e*100}],SS:[P,function(e){this.milliseconds=e*10}],SSS:[Ae,function(e){this.milliseconds=+e}],s:[F,R(`seconds`)],ss:[F,R(`seconds`)],m:[F,R(`minutes`)],mm:[F,R(`minutes`)],H:[F,R(`hours`)],h:[F,R(`hours`)],HH:[F,R(`hours`)],hh:[F,R(`hours`)],D:[F,R(`day`)],DD:[P,R(`day`)],Do:[I,function(e){var t=L.ordinal,n=e.match(/\d+/);if(this.day=n[0],t)for(var r=1;r<=31;r+=1)t(r).replace(/\[|\]/g,``)===e&&(this.day=r)}],w:[F,R(`week`)],ww:[P,R(`week`)],M:[F,R(`month`)],MM:[P,R(`month`)],MMM:[I,function(e){var t=Le(`months`),n=(Le(`monthsShort`)||t.map(function(e){return e.slice(0,3)})).indexOf(e)+1;if(n<1)throw Error();this.month=n%12||n}],MMMM:[I,function(e){var t=Le(`months`).indexOf(e)+1;if(t<1)throw Error();this.month=t%12||t}],Y:[Me,R(`year`)],YY:[P,function(e){this.year=Pe(e)}],YYYY:[je,R(`year`)],Z:Ie,ZZ:Ie};function Be(e){var t=e.afternoon;if(t!==void 0){var n=e.hours;t?n<12&&(e.hours+=12):n===12&&(e.hours=0),delete e.afternoon}}function Ve(e){e=De(e,L&&L.formats);for(var t=e.match(Oe),n=t.length,r=0;r<n;r+=1){var i=t[r],a=ze[i],o=a&&a[0],s=a&&a[1];s?t[r]={regex:o,parser:s}:t[r]=i.replace(/^\[|\]$/g,``)}return function(e){for(var r={},i=0,a=0;i<n;i+=1){var o=t[i];if(typeof o==`string`)a+=o.length;else{var s=o.regex,c=o.parser,l=e.slice(a),u=s.exec(l)[0];c.call(r,u),e=e.replace(u,``)}}return Be(r),r}}var He=function(e,t,n,r){try{if([`x`,`X`].indexOf(t)>-1)return new Date((t===`X`?1e3:1)*e);var i=Ve(t)(e),a=i.year,o=i.month,s=i.day,c=i.hours,l=i.minutes,u=i.seconds,d=i.milliseconds,f=i.zone,p=i.week,m=new Date,h=s||(!a&&!o?m.getDate():1),g=a||m.getFullYear(),_=0;(!a||o)&&(_=o>0?o-1:m.getMonth());var v=c||0,y=l||0,b=u||0,x=d||0;if(f)return new Date(Date.UTC(g,_,h,v,y,b,x+f.offset*60*1e3));if(n)return new Date(Date.UTC(g,_,h,v,y,b,x));var S=new Date(g,_,h,v,y,b,x);return p&&(S=r(S).week(p).toDate()),S}catch{return new Date(``)}},Ue=(function(e,t,n){n.p.customParseFormat=!0,e&&e.parseTwoDigitYear&&(Pe=e.parseTwoDigitYear);var r=t.prototype,i=r.parse;r.parse=function(e){var t=e.date,r=e.utc,a=e.args;this.$u=r;var o=a[1];if(typeof o==`string`){var s=a[2]===!0,c=a[3]===!0,l=s||c,u=a[2];c&&(u=a[2]),L=this.$locale(),!s&&u&&(L=n.Ls[u]),this.$d=He(t,o,r,n),this.init(),u&&u!==!0&&(this.$L=this.locale(u).$L),l&&t!=this.format(o)&&(this.$d=new Date(``)),L={}}else if(o instanceof Array)for(var d=o.length,f=1;f<=d;f+=1){a[1]=o[f-1];var p=n.apply(this,a);if(p.isValid()){this.$d=p.$d,this.$L=p.$L,this.init();break}f===d&&(this.$d=new Date(``))}else i.call(this,e)}}),We=(function(e,t){var n=t.prototype,r=n.format;n.format=function(e){var t=this,n=this.$locale();if(!this.isValid())return r.bind(this)(e);var i=this.$utils(),a=(e||`YYYY-MM-DDTHH:mm:ssZ`).replace(/\[([^\]]+)]|Q|wo|ww|w|WW|W|zzz|z|gggg|GGGG|Do|X|x|k{1,2}|S/g,function(e){switch(e){case`Q`:return Math.ceil((t.$M+1)/3);case`Do`:return n.ordinal(t.$D);case`gggg`:return t.weekYear();case`GGGG`:return t.isoWeekYear();case`wo`:return n.ordinal(t.week(),`W`);case`w`:case`ww`:return i.s(t.week(),e===`w`?1:2,`0`);case`W`:case`WW`:return i.s(t.isoWeek(),e===`W`?1:2,`0`);case`k`:case`kk`:return i.s(String(t.$H===0?24:t.$H),e===`k`?1:2,`0`);case`X`:return Math.floor(t.$d.getTime()/1e3);case`x`:return t.$d.getTime();case`z`:return`[`+t.offsetName()+`]`;case`zzz`:return`[`+t.offsetName(`long`)+`]`;default:return e}});return r.bind(this)(a)}}),Ge=s*365,Ke=Ge/12,qe=/^(-|\+)?P(?:([-+]?[0-9,.]*)Y)?(?:([-+]?[0-9,.]*)M)?(?:([-+]?[0-9,.]*)W)?(?:([-+]?[0-9,.]*)D)?(?:T(?:([-+]?[0-9,.]*)H)?(?:([-+]?[0-9,.]*)M)?(?:([-+]?[0-9,.]*)S)?)?$/,Je=/\[([^\]]+)]|YYYY|YY|Y|M{1,2}|D{1,2}|H{1,2}|m{1,2}|s{1,2}|SSS/g,z={years:Ge,months:Ke,days:s,hours:c,minutes:t,seconds:a,milliseconds:1,weeks:u},Ye=function(e){return e instanceof $e},Xe,B,V=function(e,t,n){return new $e(e,n,t.$l)},H=function(e){return B.p(e)+`s`},Ze=function(e){return e<0},U=function(e){return Ze(e)?Math.ceil(e):Math.floor(e)},Qe=function(e){return Math.abs(e)},W=function(e,t){return e?Ze(e)?{negative:!0,format:``+Qe(e)+t}:{negative:!1,format:``+e+t}:{negative:!1,format:``}},$e=function(){function e(e,t,n){var r=this;if(this.$d={},this.$l=n,e===void 0&&(this.$ms=0,this.parseFromMilliseconds()),t)return V(e*z[H(t)],this);if(typeof e==`number`)return this.$ms=e,this.parseFromMilliseconds(),this;if(typeof e==`object`)return Object.keys(e).forEach(function(t){r.$d[H(t)]=e[t]}),this.calMilliseconds(),this;if(typeof e==`string`){var i=e.match(qe);if(i){var a=i.slice(2).map(function(e){return e==null?0:Number(e)});return this.$d.years=a[0],this.$d.months=a[1],this.$d.weeks=a[2],this.$d.days=a[3],this.$d.hours=a[4],this.$d.minutes=a[5],this.$d.seconds=a[6],this.calMilliseconds(),this}}return this}var n=e.prototype;return n.calMilliseconds=function(){var e=this;this.$ms=Object.keys(this.$d).reduce(function(t,n){return t+(e.$d[n]||0)*z[n]},0)},n.parseFromMilliseconds=function(){var e=this.$ms;this.$d.years=U(e/Ge),e%=Ge,this.$d.months=U(e/Ke),e%=Ke,this.$d.days=U(e/s),e%=s,this.$d.hours=U(e/c),e%=c,this.$d.minutes=U(e/t),e%=t,this.$d.seconds=U(e/a),e%=a,this.$d.milliseconds=e},n.toISOString=function(){var e=W(this.$d.years,`Y`),t=W(this.$d.months,`M`),n=+this.$d.days||0;this.$d.weeks&&(n+=this.$d.weeks*7);var r=W(n,`D`),i=W(this.$d.hours,`H`),a=W(this.$d.minutes,`M`),o=this.$d.seconds||0;this.$d.milliseconds&&(o+=this.$d.milliseconds/1e3,o=Math.round(o*1e3)/1e3);var s=W(o,`S`),c=e.negative||t.negative||r.negative||i.negative||a.negative||s.negative,l=i.format||a.format||s.format?`T`:``,u=(c?`-`:``)+`P`+e.format+t.format+r.format+l+i.format+a.format+s.format;return u===`P`||u===`-P`?`P0D`:u},n.toJSON=function(){return this.toISOString()},n.format=function(e){var t=e||`YYYY-MM-DDTHH:mm:ss`,n={Y:this.$d.years,YY:B.s(this.$d.years,2,`0`),YYYY:B.s(this.$d.years,4,`0`),M:this.$d.months,MM:B.s(this.$d.months,2,`0`),D:this.$d.days,DD:B.s(this.$d.days,2,`0`),H:this.$d.hours,HH:B.s(this.$d.hours,2,`0`),m:this.$d.minutes,mm:B.s(this.$d.minutes,2,`0`),s:this.$d.seconds,ss:B.s(this.$d.seconds,2,`0`),SSS:B.s(this.$d.milliseconds,3,`0`)};return t.replace(Je,function(e,t){return t||String(n[e])})},n.as=function(e){return this.$ms/z[H(e)]},n.get=function(e){var t=this.$ms,n=H(e);return n===`milliseconds`?t%=1e3:t=n===`weeks`?U(t/z[n]):this.$d[n],t||0},n.add=function(e,t,n){var r=t?e*z[H(t)]:Ye(e)?e.$ms:V(e,this).$ms;return V(this.$ms+r*(n?-1:1),this)},n.subtract=function(e,t){return this.add(e,t,!0)},n.locale=function(e){var t=this.clone();return t.$l=e,t},n.clone=function(){return V(this.$ms,this)},n.humanize=function(e){return Xe().add(this.$ms,`ms`).locale(this.$l).fromNow(!e)},n.valueOf=function(){return this.asMilliseconds()},n.milliseconds=function(){return this.get(`milliseconds`)},n.asMilliseconds=function(){return this.as(`milliseconds`)},n.seconds=function(){return this.get(`seconds`)},n.asSeconds=function(){return this.as(`seconds`)},n.minutes=function(){return this.get(`minutes`)},n.asMinutes=function(){return this.as(`minutes`)},n.hours=function(){return this.get(`hours`)},n.asHours=function(){return this.as(`hours`)},n.days=function(){return this.get(`days`)},n.asDays=function(){return this.as(`days`)},n.weeks=function(){return this.get(`weeks`)},n.asWeeks=function(){return this.as(`weeks`)},n.months=function(){return this.get(`months`)},n.asMonths=function(){return this.as(`months`)},n.years=function(){return this.get(`years`)},n.asYears=function(){return this.as(`years`)},e}(),et=function(e,t,n){return e.add(t.years()*n,`y`).add(t.months()*n,`M`).add(t.days()*n,`d`).add(t.hours()*n,`h`).add(t.minutes()*n,`m`).add(t.seconds()*n,`s`).add(t.milliseconds()*n,`ms`)},tt=(function(e,t,n){Xe=n,B=n().$utils(),n.duration=function(e,t){return V(e,{$l:n.locale()},t)},n.isDuration=Ye;var r=t.prototype.add,i=t.prototype.subtract;t.prototype.add=function(e,t){return Ye(e)?et(this,e,1):r.bind(this)(e,t)},t.prototype.subtract=function(e,t){return Ye(e)?et(this,e,-1):i.bind(this)(e,t)}}),nt=(function(){var t=e(function(e,t,n,r){for(n||={},r=e.length;r--;n[e[r]]=t);return n},`o`),n=[6,8,10,12,13,14,15,16,17,18,20,21,22,23,24,25,26,27,28,29,30,31,33,35,36,38,40],r=[1,26],i=[1,27],a=[1,28],o=[1,29],s=[1,30],c=[1,31],l=[1,32],u=[1,33],d=[1,34],f=[1,9],p=[1,10],m=[1,11],h=[1,12],g=[1,13],_=[1,14],v=[1,15],y=[1,16],b=[1,19],x=[1,20],S=[1,21],C=[1,22],w=[1,23],T=[1,25],E=[1,35],D={trace:e(function(){},`trace`),yy:{},symbols_:{error:2,start:3,gantt:4,document:5,EOF:6,line:7,SPACE:8,statement:9,NL:10,weekday:11,weekday_monday:12,weekday_tuesday:13,weekday_wednesday:14,weekday_thursday:15,weekday_friday:16,weekday_saturday:17,weekday_sunday:18,weekend:19,weekend_friday:20,weekend_saturday:21,dateFormat:22,inclusiveEndDates:23,topAxis:24,axisFormat:25,tickInterval:26,excludes:27,includes:28,todayMarker:29,title:30,acc_title:31,acc_title_value:32,acc_descr:33,acc_descr_value:34,acc_descr_multiline_value:35,section:36,clickStatement:37,taskTxt:38,taskData:39,click:40,callbackname:41,callbackargs:42,href:43,clickStatementDebug:44,$accept:0,$end:1},terminals_:{2:`error`,4:`gantt`,6:`EOF`,8:`SPACE`,10:`NL`,12:`weekday_monday`,13:`weekday_tuesday`,14:`weekday_wednesday`,15:`weekday_thursday`,16:`weekday_friday`,17:`weekday_saturday`,18:`weekday_sunday`,20:`weekend_friday`,21:`weekend_saturday`,22:`dateFormat`,23:`inclusiveEndDates`,24:`topAxis`,25:`axisFormat`,26:`tickInterval`,27:`excludes`,28:`includes`,29:`todayMarker`,30:`title`,31:`acc_title`,32:`acc_title_value`,33:`acc_descr`,34:`acc_descr_value`,35:`acc_descr_multiline_value`,36:`section`,38:`taskTxt`,39:`taskData`,40:`click`,41:`callbackname`,42:`callbackargs`,43:`href`},productions_:[0,[3,3],[5,0],[5,2],[7,2],[7,1],[7,1],[7,1],[11,1],[11,1],[11,1],[11,1],[11,1],[11,1],[11,1],[19,1],[19,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,1],[9,2],[9,2],[9,1],[9,1],[9,1],[9,2],[37,2],[37,3],[37,3],[37,4],[37,3],[37,4],[37,2],[44,2],[44,3],[44,3],[44,4],[44,3],[44,4],[44,2]],performAction:e(function(e,t,n,r,i,a,o){var s=a.length-1;switch(i){case 1:return a[s-1];case 2:this.$=[];break;case 3:a[s-1].push(a[s]),this.$=a[s-1];break;case 4:case 5:this.$=a[s];break;case 6:case 7:this.$=[];break;case 8:r.setWeekday(`monday`);break;case 9:r.setWeekday(`tuesday`);break;case 10:r.setWeekday(`wednesday`);break;case 11:r.setWeekday(`thursday`);break;case 12:r.setWeekday(`friday`);break;case 13:r.setWeekday(`saturday`);break;case 14:r.setWeekday(`sunday`);break;case 15:r.setWeekend(`friday`);break;case 16:r.setWeekend(`saturday`);break;case 17:r.setDateFormat(a[s].substr(11)),this.$=a[s].substr(11);break;case 18:r.enableInclusiveEndDates(),this.$=a[s].substr(18);break;case 19:r.TopAxis(),this.$=a[s].substr(8);break;case 20:r.setAxisFormat(a[s].substr(11)),this.$=a[s].substr(11);break;case 21:r.setTickInterval(a[s].substr(13)),this.$=a[s].substr(13);break;case 22:r.setExcludes(a[s].substr(9)),this.$=a[s].substr(9);break;case 23:r.setIncludes(a[s].substr(9)),this.$=a[s].substr(9);break;case 24:r.setTodayMarker(a[s].substr(12)),this.$=a[s].substr(12);break;case 27:r.setDiagramTitle(a[s].substr(6)),this.$=a[s].substr(6);break;case 28:this.$=a[s].trim(),r.setAccTitle(this.$);break;case 29:case 30:this.$=a[s].trim(),r.setAccDescription(this.$);break;case 31:r.addSection(a[s].substr(8)),this.$=a[s].substr(8);break;case 33:r.addTask(a[s-1],a[s]),this.$=`task`;break;case 34:this.$=a[s-1],r.setClickEvent(a[s-1],a[s],null);break;case 35:this.$=a[s-2],r.setClickEvent(a[s-2],a[s-1],a[s]);break;case 36:this.$=a[s-2],r.setClickEvent(a[s-2],a[s-1],null),r.setLink(a[s-2],a[s]);break;case 37:this.$=a[s-3],r.setClickEvent(a[s-3],a[s-2],a[s-1]),r.setLink(a[s-3],a[s]);break;case 38:this.$=a[s-2],r.setClickEvent(a[s-2],a[s],null),r.setLink(a[s-2],a[s-1]);break;case 39:this.$=a[s-3],r.setClickEvent(a[s-3],a[s-1],a[s]),r.setLink(a[s-3],a[s-2]);break;case 40:this.$=a[s-1],r.setLink(a[s-1],a[s]);break;case 41:case 47:this.$=a[s-1]+` `+a[s];break;case 42:case 43:case 45:this.$=a[s-2]+` `+a[s-1]+` `+a[s];break;case 44:case 46:this.$=a[s-3]+` `+a[s-2]+` `+a[s-1]+` `+a[s]}},`anonymous`),table:[{3:1,4:[1,2]},{1:[3]},t(n,[2,2],{5:3}),{6:[1,4],7:5,8:[1,6],9:7,10:[1,8],11:17,12:r,13:i,14:a,15:o,16:s,17:c,18:l,19:18,20:u,21:d,22:f,23:p,24:m,25:h,26:g,27:_,28:v,29:y,30:b,31:x,33:S,35:C,36:w,37:24,38:T,40:E},t(n,[2,7],{1:[2,1]}),t(n,[2,3]),{9:36,11:17,12:r,13:i,14:a,15:o,16:s,17:c,18:l,19:18,20:u,21:d,22:f,23:p,24:m,25:h,26:g,27:_,28:v,29:y,30:b,31:x,33:S,35:C,36:w,37:24,38:T,40:E},t(n,[2,5]),t(n,[2,6]),t(n,[2,17]),t(n,[2,18]),t(n,[2,19]),t(n,[2,20]),t(n,[2,21]),t(n,[2,22]),t(n,[2,23]),t(n,[2,24]),t(n,[2,25]),t(n,[2,26]),t(n,[2,27]),{32:[1,37]},{34:[1,38]},t(n,[2,30]),t(n,[2,31]),t(n,[2,32]),{39:[1,39]},t(n,[2,8]),t(n,[2,9]),t(n,[2,10]),t(n,[2,11]),t(n,[2,12]),t(n,[2,13]),t(n,[2,14]),t(n,[2,15]),t(n,[2,16]),{41:[1,40],43:[1,41]},t(n,[2,4]),t(n,[2,28]),t(n,[2,29]),t(n,[2,33]),t(n,[2,34],{42:[1,42],43:[1,43]}),t(n,[2,40],{41:[1,44]}),t(n,[2,35],{43:[1,45]}),t(n,[2,36]),t(n,[2,38],{42:[1,46]}),t(n,[2,37]),t(n,[2,39])],defaultActions:{},parseError:e(function(e,t){if(t.recoverable)this.trace(e);else{var n=Error(e);throw n.hash=t,n}},`parseError`),parse:e(function(t){var n=this,r=[0],i=[],a=[null],o=[],s=this.table,c=``,l=0,u=0,d=0,f=2,p=1,m=o.slice.call(arguments,1),h=Object.create(this.lexer),g={yy:{}};for(var _ in this.yy)Object.prototype.hasOwnProperty.call(this.yy,_)&&(g.yy[_]=this.yy[_]);h.setInput(t,g.yy),g.yy.lexer=h,g.yy.parser=this,h.yylloc===void 0&&(h.yylloc={});var v=h.yylloc;o.push(v);var y=h.options&&h.options.ranges;this.parseError=typeof g.yy.parseError==`function`?g.yy.parseError:Object.getPrototypeOf(this).parseError;function b(e){r.length-=2*e,a.length-=e,o.length-=e}e(b,`popStack`);function x(){var e=i.pop()||h.lex()||p;return typeof e!=`number`&&(e instanceof Array&&(i=e,e=i.pop()),e=n.symbols_[e]||e),e}e(x,`lex`);for(var S,C,w,T,E,D={},O,k,ee,A;;){if(w=r[r.length-1],this.defaultActions[w]?T=this.defaultActions[w]:(S??=x(),T=s[w]&&s[w][S]),T===void 0||!T.length||!T[0]){var j=``;for(O in A=[],s[w])this.terminals_[O]&&O>f&&A.push(`'`+this.terminals_[O]+`'`);j=h.showPosition?`Parse error on line `+(l+1)+`:
`+h.showPosition()+`
Expecting `+A.join(`, `)+`, got '`+(this.terminals_[S]||S)+`'`:`Parse error on line `+(l+1)+`: Unexpected `+(S==p?`end of input`:`'`+(this.terminals_[S]||S)+`'`),this.parseError(j,{text:h.match,token:this.terminals_[S]||S,line:h.yylineno,loc:v,expected:A})}if(T[0]instanceof Array&&T.length>1)throw Error(`Parse Error: multiple actions possible at state: `+w+`, token: `+S);switch(T[0]){case 1:r.push(S),a.push(h.yytext),o.push(h.yylloc),r.push(T[1]),S=null,C?(S=C,C=null):(u=h.yyleng,c=h.yytext,l=h.yylineno,v=h.yylloc,d>0&&d--);break;case 2:if(k=this.productions_[T[1]][1],D.$=a[a.length-k],D._$={first_line:o[o.length-(k||1)].first_line,last_line:o[o.length-1].last_line,first_column:o[o.length-(k||1)].first_column,last_column:o[o.length-1].last_column},y&&(D._$.range=[o[o.length-(k||1)].range[0],o[o.length-1].range[1]]),E=this.performAction.apply(D,[c,u,l,g.yy,T[1],a,o].concat(m)),E!==void 0)return E;k&&(r=r.slice(0,-1*k*2),a=a.slice(0,-1*k),o=o.slice(0,-1*k)),r.push(this.productions_[T[1]][0]),a.push(D.$),o.push(D._$),ee=s[r[r.length-2]][r[r.length-1]],r.push(ee);break;case 3:return!0}}return!0},`parse`)};D.lexer=(function(){return{EOF:1,parseError:e(function(e,t){if(this.yy.parser)this.yy.parser.parseError(e,t);else throw Error(e)},`parseError`),setInput:e(function(e,t){return this.yy=t||this.yy||{},this._input=e,this._more=this._backtrack=this.done=!1,this.yylineno=this.yyleng=0,this.yytext=this.matched=this.match=``,this.conditionStack=[`INITIAL`],this.yylloc={first_line:1,first_column:0,last_line:1,last_column:0},this.options.ranges&&(this.yylloc.range=[0,0]),this.offset=0,this},`setInput`),input:e(function(){var e=this._input[0];return this.yytext+=e,this.yyleng++,this.offset++,this.match+=e,this.matched+=e,e.match(/(?:\r\n?|\n).*/g)?(this.yylineno++,this.yylloc.last_line++):this.yylloc.last_column++,this.options.ranges&&this.yylloc.range[1]++,this._input=this._input.slice(1),e},`input`),unput:e(function(e){var t=e.length,n=e.split(/(?:\r\n?|\n)/g);this._input=e+this._input,this.yytext=this.yytext.substr(0,this.yytext.length-t),this.offset-=t;var r=this.match.split(/(?:\r\n?|\n)/g);this.match=this.match.substr(0,this.match.length-1),this.matched=this.matched.substr(0,this.matched.length-1),n.length-1&&(this.yylineno-=n.length-1);var i=this.yylloc.range;return this.yylloc={first_line:this.yylloc.first_line,last_line:this.yylineno+1,first_column:this.yylloc.first_column,last_column:n?(n.length===r.length?this.yylloc.first_column:0)+r[r.length-n.length].length-n[0].length:this.yylloc.first_column-t},this.options.ranges&&(this.yylloc.range=[i[0],i[0]+this.yyleng-t]),this.yyleng=this.yytext.length,this},`unput`),more:e(function(){return this._more=!0,this},`more`),reject:e(function(){if(this.options.backtrack_lexer)this._backtrack=!0;else return this.parseError(`Lexical error on line `+(this.yylineno+1)+`. You can only invoke reject() in the lexer when the lexer is of the backtracking persuasion (options.backtrack_lexer = true).
`+this.showPosition(),{text:``,token:null,line:this.yylineno});return this},`reject`),less:e(function(e){this.unput(this.match.slice(e))},`less`),pastInput:e(function(){var e=this.matched.substr(0,this.matched.length-this.match.length);return(e.length>20?`...`:``)+e.substr(-20).replace(/\n/g,``)},`pastInput`),upcomingInput:e(function(){var e=this.match;return e.length<20&&(e+=this._input.substr(0,20-e.length)),(e.substr(0,20)+(e.length>20?`...`:``)).replace(/\n/g,``)},`upcomingInput`),showPosition:e(function(){var e=this.pastInput(),t=Array(e.length+1).join(`-`);return e+this.upcomingInput()+`
`+t+`^`},`showPosition`),test_match:e(function(e,t){var n,r,i;if(this.options.backtrack_lexer&&(i={yylineno:this.yylineno,yylloc:{first_line:this.yylloc.first_line,last_line:this.last_line,first_column:this.yylloc.first_column,last_column:this.yylloc.last_column},yytext:this.yytext,match:this.match,matches:this.matches,matched:this.matched,yyleng:this.yyleng,offset:this.offset,_more:this._more,_input:this._input,yy:this.yy,conditionStack:this.conditionStack.slice(0),done:this.done},this.options.ranges&&(i.yylloc.range=this.yylloc.range.slice(0))),r=e[0].match(/(?:\r\n?|\n).*/g),r&&(this.yylineno+=r.length),this.yylloc={first_line:this.yylloc.last_line,last_line:this.yylineno+1,first_column:this.yylloc.last_column,last_column:r?r[r.length-1].length-r[r.length-1].match(/\r?\n?/)[0].length:this.yylloc.last_column+e[0].length},this.yytext+=e[0],this.match+=e[0],this.matches=e,this.yyleng=this.yytext.length,this.options.ranges&&(this.yylloc.range=[this.offset,this.offset+=this.yyleng]),this._more=!1,this._backtrack=!1,this._input=this._input.slice(e[0].length),this.matched+=e[0],n=this.performAction.call(this,this.yy,this,t,this.conditionStack[this.conditionStack.length-1]),this.done&&this._input&&(this.done=!1),n)return n;if(this._backtrack){for(var a in i)this[a]=i[a];return!1}return!1},`test_match`),next:e(function(){if(this.done)return this.EOF;this._input||(this.done=!0);var e,t,n,r;this._more||(this.yytext=``,this.match=``);for(var i=this._currentRules(),a=0;a<i.length;a++)if(n=this._input.match(this.rules[i[a]]),n&&(!t||n[0].length>t[0].length)){if(t=n,r=a,this.options.backtrack_lexer){if(e=this.test_match(n,i[a]),e!==!1)return e;if(this._backtrack){t=!1;continue}return!1}if(!this.options.flex)break}return t?(e=this.test_match(t,i[r]),e!==!1&&e):this._input===``?this.EOF:this.parseError(`Lexical error on line `+(this.yylineno+1)+`. Unrecognized text.
`+this.showPosition(),{text:``,token:null,line:this.yylineno})},`next`),lex:e(function(){return this.next()||this.lex()},`lex`),begin:e(function(e){this.conditionStack.push(e)},`begin`),popState:e(function(){return this.conditionStack.length-1>0?this.conditionStack.pop():this.conditionStack[0]},`popState`),_currentRules:e(function(){return this.conditionStack.length&&this.conditionStack[this.conditionStack.length-1]?this.conditions[this.conditionStack[this.conditionStack.length-1]].rules:this.conditions.INITIAL.rules},`_currentRules`),topState:e(function(e){return e=this.conditionStack.length-1-Math.abs(e||0),e>=0?this.conditionStack[e]:`INITIAL`},`topState`),pushState:e(function(e){this.begin(e)},`pushState`),stateStackSize:e(function(){return this.conditionStack.length},`stateStackSize`),options:{"case-insensitive":!0},performAction:e(function(e,t,n,r){switch(n){case 0:return this.begin(`open_directive`),`open_directive`;case 1:return this.begin(`acc_title`),31;case 2:return this.popState(),`acc_title_value`;case 3:return this.begin(`acc_descr`),33;case 4:return this.popState(),`acc_descr_value`;case 5:this.begin(`acc_descr_multiline`);break;case 6:this.popState();break;case 7:return`acc_descr_multiline_value`;case 8:break;case 9:break;case 10:break;case 11:return 10;case 12:break;case 13:break;case 14:this.begin(`href`);break;case 15:this.popState();break;case 16:return 43;case 17:this.begin(`callbackname`);break;case 18:this.popState();break;case 19:this.popState(),this.begin(`callbackargs`);break;case 20:return 41;case 21:this.popState();break;case 22:return 42;case 23:this.begin(`click`);break;case 24:this.popState();break;case 25:return 40;case 26:return 4;case 27:return 22;case 28:return 23;case 29:return 24;case 30:return 25;case 31:return 26;case 32:return 28;case 33:return 27;case 34:return 29;case 35:return 12;case 36:return 13;case 37:return 14;case 38:return 15;case 39:return 16;case 40:return 17;case 41:return 18;case 42:return 20;case 43:return 21;case 44:return`date`;case 45:return 30;case 46:return`accDescription`;case 47:return 36;case 48:return 38;case 49:return 39;case 50:return`:`;case 51:return 6;case 52:return`INVALID`}},`anonymous`),rules:[/^(?:%%\{)/i,/^(?:accTitle\s*:\s*)/i,/^(?:(?!\n||)*[^\n]*)/i,/^(?:accDescr\s*:\s*)/i,/^(?:(?!\n||)*[^\n]*)/i,/^(?:accDescr\s*\{\s*)/i,/^(?:[\}])/i,/^(?:[^\}]*)/i,/^(?:%%(?!\{)*[^\n]*)/i,/^(?:[^\}]%%*[^\n]*)/i,/^(?:%%*[^\n]*[\n]*)/i,/^(?:[\n]+)/i,/^(?:\s+)/i,/^(?:%[^\n]*)/i,/^(?:href[\s]+["])/i,/^(?:["])/i,/^(?:[^"]*)/i,/^(?:call[\s]+)/i,/^(?:\([\s]*\))/i,/^(?:\()/i,/^(?:[^(]*)/i,/^(?:\))/i,/^(?:[^)]*)/i,/^(?:click[\s]+)/i,/^(?:[\s\n])/i,/^(?:[^\s\n]*)/i,/^(?:gantt\b)/i,/^(?:dateFormat\s[^#\n;]+)/i,/^(?:inclusiveEndDates\b)/i,/^(?:topAxis\b)/i,/^(?:axisFormat\s[^#\n;]+)/i,/^(?:tickInterval\s[^#\n;]+)/i,/^(?:includes\s[^#\n;]+)/i,/^(?:excludes\s[^#\n;]+)/i,/^(?:todayMarker\s[^\n;]+)/i,/^(?:weekday\s+monday\b)/i,/^(?:weekday\s+tuesday\b)/i,/^(?:weekday\s+wednesday\b)/i,/^(?:weekday\s+thursday\b)/i,/^(?:weekday\s+friday\b)/i,/^(?:weekday\s+saturday\b)/i,/^(?:weekday\s+sunday\b)/i,/^(?:weekend\s+friday\b)/i,/^(?:weekend\s+saturday\b)/i,/^(?:\d\d\d\d-\d\d-\d\d\b)/i,/^(?:title\s[^\n]+)/i,/^(?:accDescription\s[^#\n;]+)/i,/^(?:section\s[^\n]+)/i,/^(?:[^:\n]+)/i,/^(?::[^#\n;]+)/i,/^(?::)/i,/^(?:$)/i,/^(?:.)/i],conditions:{acc_descr_multiline:{rules:[6,7],inclusive:!1},acc_descr:{rules:[4],inclusive:!1},acc_title:{rules:[2],inclusive:!1},callbackargs:{rules:[21,22],inclusive:!1},callbackname:{rules:[18,19,20],inclusive:!1},href:{rules:[15,16],inclusive:!1},click:{rules:[24,25],inclusive:!1},INITIAL:{rules:[0,1,3,5,8,9,10,11,12,13,14,17,23,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40,41,42,43,44,45,46,47,48,49,50,51,52],inclusive:!0}}}})();function O(){this.yy={}}return e(O,`Parser`),O.prototype=D,D.Parser=O,new O})();nt.parser=nt;var rt=nt;i.extend(we),i.extend(Ue),i.extend(We);var it={friday:5,saturday:6},G=``,at=``,ot=void 0,st=``,K=[],q=[],ct=new Map,lt=[],ut=[],J=``,dt=``,ft=[`active`,`done`,`crit`,`milestone`,`vert`],pt=[],Y=``,mt=!1,ht=!1,gt=`sunday`,_t=`saturday`,vt=0,yt=e(function(){lt=[],ut=[],J=``,pt=[],$t=0,nn=void 0,rn=void 0,Z=[],G=``,at=``,dt=``,ot=void 0,st=``,K=[],q=[],mt=!1,ht=!1,vt=0,ct=new Map,Y=``,m(),gt=`sunday`,_t=`saturday`},`clear`),bt=e(function(e){Y=e},`setDiagramId`),xt=e(function(e){at=e},`setAxisFormat`),St=e(function(){return at},`getAxisFormat`),Ct=e(function(e){ot=e},`setTickInterval`),wt=e(function(){return ot},`getTickInterval`),Tt=e(function(e){st=e},`setTodayMarker`),Et=e(function(){return st},`getTodayMarker`),Dt=e(function(e){G=e},`setDateFormat`),Ot=e(function(){mt=!0},`enableInclusiveEndDates`),kt=e(function(){return mt},`endDatesAreInclusive`),At=e(function(){ht=!0},`enableTopAxis`),jt=e(function(){return ht},`topAxisEnabled`),Mt=e(function(e){dt=e},`setDisplayMode`),Nt=e(function(){return dt},`getDisplayMode`),Pt=e(function(){return G},`getDateFormat`),Ft=e((e,t)=>{let n=t.toLowerCase().split(/[\s,]+/).filter(e=>e!==``);return[...new Set([...e,...n])]},`mergeTokens`),It=e(function(e){K=Ft(K,e)},`setIncludes`),Lt=e(function(){return K},`getIncludes`),Rt=e(function(e){q=Ft(q,e)},`setExcludes`),zt=e(function(){return q},`getExcludes`),Bt=e(function(){return ct},`getLinks`),Vt=e(function(e){J=e,lt.push(e)},`addSection`),Ht=e(function(){return lt},`getSections`),Ut=e(function(){let e=cn(),t=0;for(;!e&&t<10;)e=cn(),t++;return ut=Z,ut},`getTasks`),Wt=e(function(e,t,n,r){let i=e.format(t.trim()),a=e.format(`YYYY-MM-DD`);return r.includes(i)||r.includes(a)?!1:n.includes(`weekends`)&&(e.isoWeekday()===it[_t]||e.isoWeekday()===it[_t]+1)||n.includes(e.format(`dddd`).toLowerCase())?!0:n.includes(i)||n.includes(a)},`isInvalidDate`),Gt=e(function(e){gt=e},`setWeekday`),Kt=e(function(){return gt},`getWeekday`),qt=e(function(e){_t=e},`setWeekend`),Jt=e(function(e,t,n,r){if(!n.length||e.manualEndTime)return;let a;a=e.startTime instanceof Date?i(e.startTime):i(e.startTime,t,!0),a=a.add(1,`d`);let o;o=e.endTime instanceof Date?i(e.endTime):i(e.endTime,t,!0);let[s,c]=Yt(a,o,t,n,r);e.endTime=s.toDate(),e.renderEndTime=c},`checkTaskDates`),Yt=e(function(e,t,n,r,i){let a=!1,o=null,s=t.add(1e4,`d`);for(;e<=t;){if(a||(o=t.toDate()),a=Wt(e,n,r,i),a&&(t=t.add(1,`d`),t>s))throw Error("Failed to find a valid date that was not excluded by `excludes` after 10,000 iterations.");e=e.add(1,`d`)}return[t,o]},`fixTaskDates`),Xt=e(function(t,n,r){if(r=r.trim(),e(e=>{let t=e.trim();return t===`x`||t===`X`},`isTimestampFormat`)(n)&&/^\d+$/.test(r))return new Date(Number(r));let a=/^after\s+(?<ids>[\d\w- ]+)/.exec(r);if(a!==null){let e=null;for(let t of a.groups.ids.split(` `)){let n=Q(t);n!==void 0&&(!e||n.endTime>e.endTime)&&(e=n)}if(e)return e.endTime;let t=new Date;return t.setHours(0,0,0,0),t}let s=i(r,n.trim(),!0);if(s.isValid())return s.toDate();{o.debug(`Invalid date:`+r),o.debug(`With date format:`+n.trim());let e=new Date(r);if(e===void 0||isNaN(e.getTime())||e.getFullYear()<-1e4||e.getFullYear()>1e4)throw Error(`Invalid date:`+r);return e}},`getStartDate`),Zt=e(function(e){let t=/^(\d+(?:\.\d+)?)([Mdhmswy]|ms)$/.exec(e.trim());return t===null?[NaN,`ms`]:[Number.parseFloat(t[1]),t[2]]},`parseDuration`),Qt=e(function(e,t,n,r=!1){n=n.trim();let a=/^until\s+(?<ids>[\d\w- ]+)/.exec(n);if(a!==null){let e=null;for(let t of a.groups.ids.split(` `)){let n=Q(t);n!==void 0&&(!e||n.startTime<e.startTime)&&(e=n)}if(e)return e.startTime;let t=new Date;return t.setHours(0,0,0,0),t}let o=i(n,t.trim(),!0);if(o.isValid())return r&&(o=o.add(1,`d`)),o.toDate();let s=i(e),[c,l]=Zt(n);if(!Number.isNaN(c)){let e=s.add(c,l);e.isValid()&&(s=e)}return s.toDate()},`getEndDate`),$t=0,X=e(function(e){return e===void 0?($t+=1,`task`+$t):e},`parseId`),en=e(function(e,t){let n;n=t.substr(0,1)===`:`?t.substr(1,t.length):t;let r=n.split(`,`),a={};mn(r,a,ft);for(let e=0;e<r.length;e++)r[e]=r[e].trim();let o=``;switch(r.length){case 1:a.id=X(),a.startTime=e.endTime,o=r[0];break;case 2:a.id=X(),a.startTime=Xt(void 0,G,r[0]),o=r[1];break;case 3:a.id=X(r[0]),a.startTime=Xt(void 0,G,r[1]),o=r[2]}return o&&(a.endTime=Qt(a.startTime,G,o,mt),a.manualEndTime=i(o,`YYYY-MM-DD`,!0).isValid(),Jt(a,G,q,K)),a},`compileData`),tn=e(function(e,t){let n;n=t.substr(0,1)===`:`?t.substr(1,t.length):t;let r=n.split(`,`),i={};mn(r,i,ft);for(let e=0;e<r.length;e++)r[e]=r[e].trim();switch(r.length){case 1:i.id=X(),i.startTime={type:`prevTaskEnd`,id:e},i.endTime={data:r[0]};break;case 2:i.id=X(),i.startTime={type:`getStartDate`,startData:r[0]},i.endTime={data:r[1]};break;case 3:i.id=X(r[0]),i.startTime={type:`getStartDate`,startData:r[1]},i.endTime={data:r[2]}}return i},`parseData`),nn,rn,Z=[],an={},on=e(function(e,t){let n={section:J,type:J,processed:!1,manualEndTime:!1,renderEndTime:null,raw:{data:t},task:e,classes:[]},r=tn(rn,t);n.raw.startTime=r.startTime,n.raw.endTime=r.endTime,n.id=r.id,n.prevTaskId=rn,n.active=r.active,n.done=r.done,n.crit=r.crit,n.milestone=r.milestone,n.vert=r.vert,n.vert?n.order=-1:(n.order=vt,vt++);let i=Z.push(n);rn=n.id,an[n.id]=i-1},`addTask`),Q=e(function(e){let t=an[e];return Z[t]},`findTaskById`),sn=e(function(e,t){let n={section:J,type:J,description:e,task:e,classes:[]},r=en(nn,t);n.startTime=r.startTime,n.endTime=r.endTime,n.id=r.id,n.active=r.active,n.done=r.done,n.crit=r.crit,n.milestone=r.milestone,n.vert=r.vert,nn=n,ut.push(n)},`addTaskOrg`),cn=e(function(){let t=e(function(e){let t=Z[e],n=``;switch(Z[e].raw.startTime.type){case`prevTaskEnd`:t.startTime=Q(t.prevTaskId).endTime;break;case`getStartDate`:n=Xt(void 0,G,Z[e].raw.startTime.startData),n&&(Z[e].startTime=n)}return Z[e].startTime&&(Z[e].endTime=Qt(Z[e].startTime,G,Z[e].raw.endTime.data,mt),Z[e].endTime&&(Z[e].processed=!0,Z[e].manualEndTime=i(Z[e].raw.endTime.data,`YYYY-MM-DD`,!0).isValid(),Jt(Z[e],G,q,K))),Z[e].processed},`compileTask`),n=!0;for(let[e,r]of Z.entries())t(e),n&&=r.processed;return n},`compileTasks`),ln=e(function(e,t){let n=t;y().securityLevel!==`loose`&&(n=(0,Se.sanitizeUrl)(t)),e.split(`,`).forEach(function(e){Q(e)!==void 0&&(fn(e,()=>{window.open(n,`_self`)}),ct.set(e,n))}),un(e,`clickable`)},`setLink`),un=e(function(e,t){e.split(`,`).forEach(function(e){let n=Q(e);n!==void 0&&n.classes.push(t)})},`setClass`),dn=e(function(e,t,n){if(y().securityLevel!==`loose`||t===void 0)return;let r=[];if(typeof n==`string`){r=n.split(/,(?=(?:(?:[^"]*"){2})*[^"]*$)/);for(let e=0;e<r.length;e++){let t=r[e].trim();t.startsWith(`"`)&&t.endsWith(`"`)&&(t=t.substr(1,t.length-2)),r[e]=t}}r.length===0&&r.push(e),Q(e)!==void 0&&fn(e,()=>{ce.runFunc(t,...r)})},`setClickFun`),fn=e(function(e,t){pt.push(function(){let n=Y?`${Y}-${e}`:e,r=document.querySelector(`[id="${n}"]`);r!==null&&r.addEventListener(`click`,function(){t()})},function(){let n=Y?`${Y}-${e}`:e,r=document.querySelector(`[id="${n}-text"]`);r!==null&&r.addEventListener(`click`,function(){t()})})},`pushFun`),pn={getConfig:e(()=>y().gantt,`getConfig`),clear:yt,setDateFormat:Dt,getDateFormat:Pt,enableInclusiveEndDates:Ot,endDatesAreInclusive:kt,enableTopAxis:At,topAxisEnabled:jt,setAxisFormat:xt,getAxisFormat:St,setTickInterval:Ct,getTickInterval:wt,setTodayMarker:Tt,getTodayMarker:Et,setAccTitle:p,getAccTitle:b,setDiagramTitle:f,getDiagramTitle:v,setDiagramId:bt,setDisplayMode:Mt,getDisplayMode:Nt,setAccDescription:d,getAccDescription:_,addSection:Vt,getSections:Ht,getTasks:Ut,addTask:on,findTaskById:Q,addTaskOrg:sn,setIncludes:It,getIncludes:Lt,setExcludes:Rt,getExcludes:zt,setClickEvent:e(function(e,t,n){e.split(`,`).forEach(function(e){dn(e,t,n)}),un(e,`clickable`)},`setClickEvent`),setLink:ln,getLinks:Bt,bindFunctions:e(function(e){pt.forEach(function(t){t(e)})},`bindFunctions`),parseDuration:Zt,isInvalidDate:Wt,setWeekday:Gt,getWeekday:Kt,setWeekend:qt};function mn(e,t,n){let r=!0;for(;r;)r=!1,n.forEach(function(n){let i=`^\\s*`+n+`\\s*$`,a=new RegExp(i);e[0].match(a)&&(t[n]=!0,e.shift(1),r=!0)})}e(mn,`getTaskTags`),i.extend(tt);var hn=e(function(){o.debug(`Something is calling, setConf, remove the call`)},`setConf`),gn={monday:j,tuesday:oe,wednesday:k,thursday:ae,friday:ne,saturday:A,sunday:O},_n=e((e,t)=>{let n=[...e].map(()=>-1/0),r=[...e].sort((e,t)=>e.startTime-t.startTime||e.order-t.order),i=0;for(let e of r)for(let r=0;r<n.length;r++)if(e.startTime>=n[r]){n[r]=e.endTime,e.order=r+t,r>i&&(i=r);break}return i},`getMaxIntersections`),$,vn=1e4,yn={parser:rt,db:pn,renderer:{setConf:hn,draw:e(function(t,n,r,a){let s=y().gantt;a.db.setDiagramId(n);let c=y().securityLevel,u;c===`sandbox`&&(u=l(`#i`+n));let d=l(c===`sandbox`?u.nodes()[0].contentDocument.body:`body`),f=c===`sandbox`?u.nodes()[0].contentDocument:document,p=f.getElementById(n);$=p.parentElement.offsetWidth,$===void 0&&($=1200),s.useWidth!==void 0&&($=s.useWidth);let m=a.db.getTasks(),_=m.filter(e=>!e.vert),v=[];for(let e of _)v.push(e.type);v=N(v);let b={},O=2*s.topPadding;if(a.db.getDisplayMode()===`compact`||s.displayMode===`compact`){let e={};for(let t of _)e[t.section]===void 0?e[t.section]=[t]:e[t.section].push(t);let t=0;for(let n of Object.keys(e)){let r=_n(e[n],t)+1;t+=r,O+=r*(s.barHeight+s.barGap),b[n]=r}}else{O+=_.length*(s.barHeight+s.barGap);for(let e of v)b[e]=_.filter(t=>t.type===e).length}p.setAttribute(`viewBox`,`0 0 `+$+` `+O);let k=d.select(`[id="${n}"]`),A=re().domain([E(m,function(e){return e.startTime}),se(m,function(e){return e.endTime})]).rangeRound([0,$-s.leftPadding-s.rightPadding]);function j(e,t){let n=e.startTime,r=t.startTime,i=0;return n>r?i=1:n<r&&(i=-1),i}e(j,`taskCompare`),m.sort(j),ne(m,$,O),h(k,O,$,s.useMaxWidth),k.append(`text`).text(a.db.getDiagramTitle()).attr(`x`,$/2).attr(`y`,s.titleTopMargin).attr(`class`,`titleText`);function ne(e,t,n){let r=s.barHeight,i=r+s.barGap,o=s.topPadding,c=s.leftPadding,l=x().domain([0,v.length]).range([`#00B9FA`,`#F95002`]).interpolate(T);oe(i,o,c,t,n,e,a.db.getExcludes(),a.db.getIncludes()),le(c,o,t,n),ae(e,i,o,c,r,l,t,n),ue(i,o,c,r,l),M(c,o,t,n)}e(ne,`makeGantt`);function ae(e,t,r,i,o,c,u){e.sort((e,t)=>e.vert===t.vert?0:e.vert?1:-1);let d=e.filter(e=>!e.vert),f=[...new Set(d.map(e=>e.order))].map(e=>d.find(t=>t.order===e));k.append(`g`).selectAll(`rect`).data(f).enter().append(`rect`).attr(`x`,0).attr(`y`,function(e,n){return n=e.order,n*t+r-2}).attr(`width`,function(){return u-s.rightPadding/2}).attr(`height`,t).attr(`class`,function(e){for(let[t,n]of v.entries())if(e.type===n)return`section section`+t%s.numberSectionStyles;return`section section0`}).enter();let p=k.append(`g`).selectAll(`rect`).data(e).enter(),m=a.db.getLinks();if(p.append(`rect`).attr(`id`,function(e){return n+`-`+e.id}).attr(`rx`,3).attr(`ry`,3).attr(`x`,function(e){return e.milestone?A(e.startTime)+i+.5*(A(e.endTime)-A(e.startTime))-.5*o:A(e.startTime)+i}).attr(`y`,function(e,n){return n=e.order,e.vert?s.gridLineStartPadding:n*t+r}).attr(`width`,function(e){return e.milestone?o:e.vert?.08*o:A(e.renderEndTime||e.endTime)-A(e.startTime)}).attr(`height`,function(e){return e.vert?d.length*(s.barHeight+s.barGap)+s.barHeight*2:o}).attr(`transform-origin`,function(e,n){return n=e.order,(A(e.startTime)+i+.5*(A(e.endTime)-A(e.startTime))).toString()+`px `+(n*t+r+.5*o).toString()+`px`}).attr(`class`,function(e){let t=``;e.classes.length>0&&(t=e.classes.join(` `));let n=0;for(let[t,r]of v.entries())e.type===r&&(n=t%s.numberSectionStyles);let r=``;return e.active?e.crit?r+=` activeCrit`:r=` active`:e.done?r=e.crit?` doneCrit`:` done`:e.crit&&(r+=` crit`),r.length===0&&(r=` task`),e.milestone&&(r=` milestone `+r),e.vert&&(r=` vert `+r),r+=n,r+=` `+t,`task`+r}),p.append(`text`).attr(`id`,function(e){return n+`-`+e.id+`-text`}).text(function(e){return e.task}).attr(`font-size`,s.fontSize).attr(`x`,function(e){let t=A(e.startTime),n=A(e.renderEndTime||e.endTime);if(e.milestone&&(t+=.5*(A(e.endTime)-A(e.startTime))-.5*o,n=t+o),e.vert)return A(e.startTime)+i;let r=this.getBBox().width;return r>n-t?n+r+1.5*s.leftPadding>u?t+i-5:n+i+5:(n-t)/2+t+i}).attr(`y`,function(e,n){return e.vert?s.gridLineStartPadding+d.length*(s.barHeight+s.barGap)+60:(n=e.order,n*t+s.barHeight/2+(s.fontSize/2-2)+r)}).attr(`text-height`,o).attr(`class`,function(e){let t=A(e.startTime),n=A(e.endTime);e.milestone&&(n=t+o);let r=this.getBBox().width,i=``;e.classes.length>0&&(i=e.classes.join(` `));let a=0;for(let[t,n]of v.entries())e.type===n&&(a=t%s.numberSectionStyles);let c=``;return e.active&&(c=e.crit?`activeCritText`+a:`activeText`+a),e.done?c=e.crit?c+` doneCritText`+a:c+` doneText`+a:e.crit&&(c=c+` critText`+a),e.milestone&&(c+=` milestoneText`),e.vert&&(c+=` vertText`),r>n-t?n+r+1.5*s.leftPadding>u?i+` taskTextOutsideLeft taskTextOutside`+a+` `+c:i+` taskTextOutsideRight taskTextOutside`+a+` `+c+` width-`+r:i+` taskText taskText`+a+` `+c+` width-`+r}),y().securityLevel===`sandbox`){let e;e=l(`#i`+n);let t=e.nodes()[0].contentDocument;p.filter(function(e){return m.has(e.id)}).each(function(e){var r=t.querySelector(`#`+CSS.escape(n+`-`+e.id)),i=t.querySelector(`#`+CSS.escape(n+`-`+e.id+`-text`));let a=r.parentNode;var o=t.createElement(`a`);o.setAttribute(`xlink:href`,m.get(e.id)),o.setAttribute(`target`,`_top`),a.appendChild(o),o.appendChild(r),o.appendChild(i)})}}e(ae,`drawRects`);function oe(e,t,r,c,l,u,d,f){if(d.length===0&&f.length===0)return;let p,m;for(let{startTime:e,endTime:t}of u)(p===void 0||e<p)&&(p=e),(m===void 0||t>m)&&(m=t);if(!p||!m)return;if(i(m).diff(i(p),`year`)>5){o.warn(`The difference between the min and max time is more than 5 years. This will cause performance issues. Skipping drawing exclude days.`);return}let h=a.db.getDateFormat(),g=[],_=null,v=i(p);for(;v.valueOf()<=m;)a.db.isInvalidDate(v,h,d,f)?_?_.end=v:_={start:v,end:v}:_&&=(g.push(_),null),v=v.add(1,`d`);k.append(`g`).selectAll(`rect`).data(g).enter().append(`rect`).attr(`id`,e=>n+`-exclude-`+e.start.format(`YYYY-MM-DD`)).attr(`x`,e=>A(e.start.startOf(`day`))+r).attr(`y`,s.gridLineStartPadding).attr(`width`,e=>A(e.end.endOf(`day`))-A(e.start.startOf(`day`))).attr(`height`,l-t-s.gridLineStartPadding).attr(`transform-origin`,function(t,n){return(A(t.start)+r+.5*(A(t.end)-A(t.start))).toString()+`px `+(n*e+.5*l).toString()+`px`}).attr(`class`,`exclude-range`)}e(oe,`drawExcludeDays`);function ce(e,t,n,r){if(n<=0||e>t)return 1/0;let a=t-e,o=i.duration({[r??`day`]:n}).asMilliseconds();return o<=0?1/0:Math.ceil(a/o)}e(ce,`getEstimatedTickCount`);function le(e,t,n,r){let i=a.db.getDateFormat(),c=a.db.getAxisFormat(),l;l=c||(i===`D`?`%d`:s.axisFormat??`%Y-%m-%d`);let u=xe(A).tickSize(-r+t+s.gridLineStartPadding).tickFormat(ie(l)),d=/^([1-9]\d*)(millisecond|second|minute|hour|day|week|month)$/.exec(a.db.getTickInterval()||s.tickInterval);if(d!==null){let e=parseInt(d[1],10);if(isNaN(e)||e<=0)o.warn(`Invalid tick interval value: "${d[1]}". Skipping custom tick interval.`);else{let t=d[2],n=a.db.getWeekday()||s.weekday,r=A.domain(),i=r[0],c=r[1],l=ce(i,c,e,t);if(l>vn)o.warn(`The tick interval "${e}${t}" would generate ${l} ticks, which exceeds the maximum allowed (${vn}). This may indicate an invalid date or time range. Skipping custom tick interval.`);else switch(t){case`millisecond`:u.ticks(S.every(e));break;case`second`:u.ticks(te.every(e));break;case`minute`:u.ticks(w.every(e));break;case`hour`:u.ticks(D.every(e));break;case`day`:u.ticks(C.every(e));break;case`week`:u.ticks(gn[n].every(e));break;case`month`:u.ticks(ee.every(e))}}}if(k.append(`g`).attr(`class`,`grid`).attr(`transform`,`translate(`+e+`, `+(r-50)+`)`).call(u).selectAll(`text`).style(`text-anchor`,`middle`).attr(`fill`,`#000`).attr(`stroke`,`none`).attr(`font-size`,10).attr(`dy`,`1em`),a.db.topAxisEnabled()||s.topAxis){let n=be(A).tickSize(-r+t+s.gridLineStartPadding).tickFormat(ie(l));if(d!==null){let e=parseInt(d[1],10);if(isNaN(e)||e<=0)o.warn(`Invalid tick interval value: "${d[1]}". Skipping custom tick interval.`);else{let t=d[2],r=a.db.getWeekday()||s.weekday,i=A.domain(),o=i[0],c=i[1];if(ce(o,c,e,t)<=vn)switch(t){case`millisecond`:n.ticks(S.every(e));break;case`second`:n.ticks(te.every(e));break;case`minute`:n.ticks(w.every(e));break;case`hour`:n.ticks(D.every(e));break;case`day`:n.ticks(C.every(e));break;case`week`:n.ticks(gn[r].every(e));break;case`month`:n.ticks(ee.every(e))}}}k.append(`g`).attr(`class`,`grid`).attr(`transform`,`translate(`+e+`, `+t+`)`).call(n).selectAll(`text`).style(`text-anchor`,`middle`).attr(`fill`,`#000`).attr(`stroke`,`none`).attr(`font-size`,10)}}e(le,`makeGrid`);function ue(e,t){let n=0,r=Object.keys(b).map(e=>[e,b[e]]);k.append(`g`).selectAll(`text`).data(r).enter().append(function(e){let t=e[0].split(g.lineBreakRegex),n=-(t.length-1)/2,r=f.createElementNS(`http://www.w3.org/2000/svg`,`text`);r.setAttribute(`dy`,n+`em`);for(let[e,n]of t.entries()){let t=f.createElementNS(`http://www.w3.org/2000/svg`,`tspan`);t.setAttribute(`alignment-baseline`,`central`),t.setAttribute(`x`,`10`),e>0&&t.setAttribute(`dy`,`1em`),t.textContent=n,r.appendChild(t)}return r}).attr(`x`,10).attr(`y`,function(i,a){if(a>0)for(let o=0;o<a;o++)return n+=r[a-1][1],i[1]*e/2+n*e+t;else return i[1]*e/2+t}).attr(`font-size`,s.sectionFontSize).attr(`class`,function(e){for(let[t,n]of v.entries())if(e[0]===n)return`sectionTitle sectionTitle`+t%s.numberSectionStyles;return`sectionTitle`})}e(ue,`vertLabels`);function M(e,t,n,r){let i=a.db.getTodayMarker();if(i===`off`)return;let o=k.append(`g`).attr(`class`,`today`),c=new Date,l=o.append(`line`);l.attr(`x1`,A(c)+e).attr(`x2`,A(c)+e).attr(`y1`,s.titleTopMargin).attr(`y2`,r-s.titleTopMargin).attr(`class`,`today`),i!==``&&l.attr(`style`,i.replace(/,/g,`;`))}e(M,`drawToday`);function N(e){let t={},n=[];for(let r=0,i=e.length;r<i;++r)Object.prototype.hasOwnProperty.call(t,e[r])||(t[e[r]]=!0,n.push(e[r]));return n}e(N,`checkUnique`)},`draw`)},styles:e(e=>`
  .mermaid-main-font {
        font-family: ${e.fontFamily};
  }

  .exclude-range {
    fill: ${e.excludeBkgColor};
  }

  .section {
    stroke: none;
    opacity: 0.2;
  }

  .section0 {
    fill: ${e.sectionBkgColor};
  }

  .section2 {
    fill: ${e.sectionBkgColor2};
  }

  .section1,
  .section3 {
    fill: ${e.altSectionBkgColor};
    opacity: 0.2;
  }

  .sectionTitle0 {
    fill: ${e.titleColor};
  }

  .sectionTitle1 {
    fill: ${e.titleColor};
  }

  .sectionTitle2 {
    fill: ${e.titleColor};
  }

  .sectionTitle3 {
    fill: ${e.titleColor};
  }

  .sectionTitle {
    text-anchor: start;
    font-family: ${e.fontFamily};
  }


  /* Grid and axis */

  .grid .tick {
    stroke: ${e.gridColor};
    opacity: 0.8;
    shape-rendering: crispEdges;
  }

  .grid .tick text {
    font-family: ${e.fontFamily};
    fill: ${e.textColor};
  }

  .grid path {
    stroke-width: 0;
  }


  /* Today line */

  .today {
    fill: none;
    stroke: ${e.todayLineColor};
    stroke-width: 2px;
  }


  /* Task styling */

  /* Default task */

  .task {
    stroke-width: 2;
  }

  .taskText {
    text-anchor: middle;
    font-family: ${e.fontFamily};
  }

  .taskTextOutsideRight {
    fill: ${e.taskTextDarkColor};
    text-anchor: start;
    font-family: ${e.fontFamily};
  }

  .taskTextOutsideLeft {
    fill: ${e.taskTextDarkColor};
    text-anchor: end;
  }


  /* Special case clickable */

  .task.clickable {
    cursor: pointer;
  }

  .taskText.clickable {
    cursor: pointer;
    fill: ${e.taskTextClickableColor} !important;
    font-weight: bold;
  }

  .taskTextOutsideLeft.clickable {
    cursor: pointer;
    fill: ${e.taskTextClickableColor} !important;
    font-weight: bold;
  }

  .taskTextOutsideRight.clickable {
    cursor: pointer;
    fill: ${e.taskTextClickableColor} !important;
    font-weight: bold;
  }


  /* Specific task settings for the sections*/

  .taskText0,
  .taskText1,
  .taskText2,
  .taskText3 {
    fill: ${e.taskTextColor};
  }

  .task0,
  .task1,
  .task2,
  .task3 {
    fill: ${e.taskBkgColor};
    stroke: ${e.taskBorderColor};
  }

  .taskTextOutside0,
  .taskTextOutside2
  {
    fill: ${e.taskTextOutsideColor};
  }

  .taskTextOutside1,
  .taskTextOutside3 {
    fill: ${e.taskTextOutsideColor};
  }


  /* Active task */

  .active0,
  .active1,
  .active2,
  .active3 {
    fill: ${e.activeTaskBkgColor};
    stroke: ${e.activeTaskBorderColor};
  }

  .activeText0,
  .activeText1,
  .activeText2,
  .activeText3 {
    fill: ${e.taskTextDarkColor} !important;
  }


  /* Completed task */

  .done0,
  .done1,
  .done2,
  .done3 {
    stroke: ${e.doneTaskBorderColor};
    fill: ${e.doneTaskBkgColor};
    stroke-width: 2;
  }

  .doneText0,
  .doneText1,
  .doneText2,
  .doneText3 {
    fill: ${e.taskTextDarkColor} !important;
  }

  /* Done task text displayed outside the bar sits against the diagram background,
     not against the done-task bar, so it must use the outside/contrast color. */
  .doneText0.taskTextOutsideLeft,
  .doneText0.taskTextOutsideRight,
  .doneText1.taskTextOutsideLeft,
  .doneText1.taskTextOutsideRight,
  .doneText2.taskTextOutsideLeft,
  .doneText2.taskTextOutsideRight,
  .doneText3.taskTextOutsideLeft,
  .doneText3.taskTextOutsideRight {
    fill: ${e.taskTextOutsideColor} !important;
  }


  /* Tasks on the critical line */

  .crit0,
  .crit1,
  .crit2,
  .crit3 {
    stroke: ${e.critBorderColor};
    fill: ${e.critBkgColor};
    stroke-width: 2;
  }

  .activeCrit0,
  .activeCrit1,
  .activeCrit2,
  .activeCrit3 {
    stroke: ${e.critBorderColor};
    fill: ${e.activeTaskBkgColor};
    stroke-width: 2;
  }

  .doneCrit0,
  .doneCrit1,
  .doneCrit2,
  .doneCrit3 {
    stroke: ${e.critBorderColor};
    fill: ${e.doneTaskBkgColor};
    stroke-width: 2;
    cursor: pointer;
    shape-rendering: crispEdges;
  }

  .milestone {
    transform: rotate(45deg) scale(0.8,0.8);
  }

  .milestoneText {
    font-style: italic;
  }
  .doneCritText0,
  .doneCritText1,
  .doneCritText2,
  .doneCritText3 {
    fill: ${e.taskTextDarkColor} !important;
  }

  /* Done-crit task text outside the bar \u2014 same reasoning as doneText above. */
  .doneCritText0.taskTextOutsideLeft,
  .doneCritText0.taskTextOutsideRight,
  .doneCritText1.taskTextOutsideLeft,
  .doneCritText1.taskTextOutsideRight,
  .doneCritText2.taskTextOutsideLeft,
  .doneCritText2.taskTextOutsideRight,
  .doneCritText3.taskTextOutsideLeft,
  .doneCritText3.taskTextOutsideRight {
    fill: ${e.taskTextOutsideColor} !important;
  }

  .vert {
    stroke: ${e.vertLineColor};
  }

  .vertText {
    font-size: 15px;
    text-anchor: middle;
    fill: ${e.vertLineColor} !important;
  }

  .activeCritText0,
  .activeCritText1,
  .activeCritText2,
  .activeCritText3 {
    fill: ${e.taskTextDarkColor} !important;
  }

  .titleText {
    text-anchor: middle;
    font-size: 18px;
    fill: ${e.titleColor||e.textColor};
    font-family: ${e.fontFamily};
  }
`,`getStyles`)};export{yn as diagram};