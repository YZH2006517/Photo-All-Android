
package studio.photoall.folio
import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.*

object FolioAuto {
 data class Draft(val book:PhotoBook,val tint:Int?)
 private data class Lab(val l:Double,val a:Double,val b:Double) {
   val c get()=hypot(a,b)
   fun dist(o:Lab)=sqrt(.55*(l-o.l).pow(2)+1.85*((a-o.a).pow(2)+(b-o.b).pow(2)))
   fun rgb():Int{
     val x=(l+.3963377774*a+.2158037573*b).pow(3); val y=(l-.1055613458*a-.0638541728*b).pow(3);val z=(l-.0894841775*a-1.2914855480*b).pow(3)
     fun tr(i:Double):Int {val q=i.coerceIn(0.0,1.0);return (255*(if(q<=.0031308)q*12.92 else 1.055*q.pow(1/2.4)-.055)).roundToInt()}
     return Color.rgb(tr(4.0767416621*x-3.3077115913*y+.2309699292*z),tr(-1.2684380046*x+2.6097574011*y-.3413193965*z),tr(-.0041960863*x-.7034186147*y+1.7076147010*z))
   }
 }
 private val neutral=Lab(.52,0.0,0.0)
 private val transfer=DoubleArray(256){val x=it/255.0;if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)}
 private fun lab(p:Int):Lab {
   val r=transfer[Color.red(p)];val g=transfer[Color.green(p)];val b=transfer[Color.blue(p)]
   val x=cbrt(.4122214708*r+.5363325363*g+.0514459929*b);val y=cbrt(.2119034982*r+.6806995451*g+.1073969566*b);val z=cbrt(.0883024619*r+.2817188376*g+.6299787005*b)
   return Lab(.2104542553*x+.793617785*y-.0040720468*z,1.9779984951*x-2.428592205*y+.4505937099*z,.0259040371*x+.7827717662*y-.808675766*z)
 }
 private class Sum {
   var w=0.0; var l=0.0; var a=0.0; var b=0.0
   fun add(x:Lab,v:Double){w+=v;l+=x.l*v;a+=x.a*v;b+=x.b*v}
   val tone get()=if(w>0)Lab(l/w,a/w,b/w) else neutral
 }
 private data class F(val photo:BookPhoto,val aspect:Double,val tone:Lab?,val hist:Array<Sum>,val weight:Double,
   val shape:DoubleArray,val detail:Double,val focusX:Double,val focusY:Double)
 private fun feature(photo:BookPhoto,image:Bitmap?):F {
   val bins=Array(24){Sum()};val shape=DoubleArray(16)
   if(image==null)return F(photo,.9,null,bins,0.0,shape,0.0,0.0,0.0)
   val side=40;val small=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888)
   android.graphics.Canvas(small).apply{
     drawColor(Color.rgb(224,224,224));drawBitmap(image,null,android.graphics.Rect(0,0,side,side),android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
   }
   val px=IntArray(side*side);small.getPixels(px,0,side,0,0,side,side);small.recycle()
   val samples=DoubleArray(side*side);val all=Sum()
   for(y in 0 until side)for(x in 0 until side){
     val i=y*side+x;val color=lab(px[i]);samples[i]=color.l
     val mid=.45+.55*max(0.0,1-abs(color.l-.56)*1.75)
     val center=.87+.13*max(0.0,1-hypot((x+.5)/side-.5,(y+.5)/side-.5)*1.43)
     val w=mid*center;all.add(color,w)
     if(color.c>.026&&color.l>.13&&color.l<.96) {
       val hue=(atan2(color.b,color.a)/(2*PI)+1)%1
       bins[min(23,(hue*24).toInt())].add(color,w*min(1.0,(color.c-.026)*9))
     }
   }
   val mean=all.tone.l
   var sx=0.0;var sy=0.0;var strength=0.0
   for(y in 0 until side)for(x in 0 until side){
     val n=y*side+x;shape[(y*4/side)*4+x*4/side]+=(samples[n]-mean)/100
     if(x<=1||y<=1||x>=side-2||y>=side-2)continue
     val dx=samples[n+1]-samples[n-1];val dy=samples[n+side]-samples[n-side]
     val u=(x+.5)/side;val v=(y+.5)/side
     val w=max(0.0,hypot(dx,dy)-.026)*max(.15,1-hypot(u-.5,v-.5)*1.35)
     sx+=u*w;sy+=v*w;strength+=w
   }
   val confidence=min(.71,strength/85)
   return F(photo,(image.width.toDouble()/image.height).coerceIn(1.0/12,12.0),all.tone,bins,all.w,shape,
     min(1.0,strength/130),if(strength>0)(sx/strength-.5)*confidence else 0.0,if(strength>0)(sy/strength-.5)*confidence else 0.0)
 }
 private fun diff(a:F,b:F):Double {
   val at=a.tone?:return .45;val bt=b.tone?:return .45
   var color=0.0
   for(i in 0..23){
     val previous=(i+23)%24;val next=(i+1)%24
     color+=abs((a.hist[i].w+.27*(a.hist[previous].w+a.hist[next].w))/max(1.0,a.weight)
         -(b.hist[i].w+.27*(b.hist[previous].w+b.hist[next].w))/max(1.0,b.weight))
   }
   val fields=a.shape.indices.sumOf{abs(a.shape[it]-b.shape[it])}
   return .76*at.dist(bt)+.12*color+.35*fields/16
 }
 private val permutations=(0..6).map{k->
   fun paths(left:List<Int>):List<List<Int>> = if(left.isEmpty())listOf(emptyList()) else left.flatMap{i->paths(left.filter{it!=i}).map{listOf(i)+it}}
   paths((0 until k).toList()).map{it.toIntArray()}
 }
 fun make(source:List<BookPhoto>,name:String,bookImage:(String,Int)->Bitmap?,manual:FolioEdition?=null,automatic:Boolean=true):Draft? {
   if(FolioCatalog.items.isEmpty())return null
   val input=source.take(200)
   val entries=if(automatic)input.map{feature(it,bookImage(it.image,120))} else emptyList()
   val candidates=entries.filter{it.tone!=null}
   val hue=Array(24){Sum()};val neutralFamily=Sum()
   val unique=ArrayList<F>()
   candidates.forEach {f->
      val repeat=unique.any{diff(it,f)<.026&&abs(ln(it.aspect/f.aspect))<.095}
      if(!repeat)unique+=f
      val mult=if(repeat).38 else 1.0
      for(i in f.hist.indices){val x=f.hist[i];if(x.w>0)hue[i].add(x.tone,mult*x.w/max(1.0,f.weight))}
      f.tone?.let{neutralFamily.add(it,mult)}
   }
   val family=if(candidates.isEmpty())null else {
      fun smooth(i:Int)=hue[i].w+.48*(hue[(i+23)%24].w+hue[(i+1)%24].w)
      var j=0
      for(i in 1..23)if(smooth(i)>smooth(j)+1e-9)j=i
      if(smooth(j)<neutralFamily.w*.058)neutralFamily.tone else Sum().also{s->for(d in -1..1){val b=hue[(j+d+24)%24];s.add(b.tone,b.w*(if(d==0)1.0 else .48))}}.tone
   }
   fun score(t:FolioEdition):Double {
      val c=family?:neutral;val base=lab(t.colors[0]).dist(c)
      val accent=t.colors.drop(2).minOf{lab(it).dist(c)}
      return min(base,base*.56+accent*.44+.043)
   }
   val t=manual?:if(family==null)FolioCatalog.items.first() else FolioCatalog.items.minBy(::score)
   val b=PhotoBook(title=name);b.installEdition(t)
   if(input.isEmpty()){b.pages.add(BookPage(layout=PageLayout.EDITION));return Draft(b,family?.rgb())}
   val gate=t.plate(180f,240f).first;val ar=gate.width().toDouble()/gate.height()
   if(!automatic) {
      b.cover=input.first().copy(placement=input.first().placement.copy())
      var at=0
      while(at<input.size){val k=LeafRecipe.capacity(t.leaf(b.pages.size));val end=min(at+k,input.size)
        b.pages.add(BookPage(layout=PageLayout.EDITION,photos=input.subList(at,end).toMutableList()));at=end}
      return Draft(b,null)
   }
   val cover=entries.minBy { .32*abs(ln(it.aspect/ar))+.75*(it.tone?.let{x->family?.dist(x)?:0.0}?:.28)-.05*it.detail }
   fun focus(p:F,aspect:Double):BookPhoto {
       val b=p.photo.copy(placement=p.photo.placement.copy())
       b.copyStyleFrom(p.photo)
       if(p.tone!=null && p.aspect>aspect+.03)b.x=(-2*p.focusX*p.aspect/(p.aspect-aspect)).toFloat().coerceIn(-.83f,.83f)
       else if(p.tone!=null&&aspect>p.aspect+.03)b.y=(-2*p.focusY*aspect/(aspect-p.aspect)).toFloat().coerceIn(-.83f,.83f)
       return b
   }
   b.cover=focus(cover,ar).copy(id=java.util.UUID.randomUUID().toString())
   val n=entries.size;val distances=DoubleArray(n*n)
   for(i in 0 until n)for(j in i+1 until n){val v=diff(entries[i],entries[j]);distances[i*n+j]=v;distances[j*n+i]=v}
   val used=BooleanArray(n);val order=ArrayList<F>(n)
   for(g in 0 until n) if(!used[g]) {
       var last=g;order+=entries[g];used[g]=true
       while(true) {
           val idx=(0 until n).filter{!used[it]&&distances[g*n+it]<=.158}.minByOrNull{.72*distances[last*n+it]+.28*distances[g*n+it]}?:break
           order+=entries[idx];used[idx]=true;last=idx
       }
   }
   val timeline=DoubleArray((n-1).coerceAtLeast(0)){diff(order[it],order[it+1])}
   val best=DoubleArray(n+1){Double.POSITIVE_INFINITY};val plan=Array(n){"window"}
   val placements=Array<IntArray?>(n){null};val ratios=Array<DoubleArray?>(n){null}
   val trials=LeafRecipe.all.map{k->
     k to LeafRecipe.boxes(k,LeafRecipe.capacity(k),true,false).map{.75*it.width()/it.height()}.toDoubleArray()
   }
   best[n]=0.0
   for(i in n-1 downTo 0) for((k,ar) in trials) {
     val count=ar.size;if(i+count>n)continue
     val matrix=Array(count){row->DoubleArray(count){col->1-exp(-abs(ln(order[i+col].aspect/ar[row]))) + .045*abs(row-col)}}
     var fit=Double.POSITIVE_INFINITY;var assignment:IntArray?=null
     for(o in permutations[count]){
       var loss=0.0
       for(j in 0 until count)loss+=matrix[j][o[j]]
       if(loss<fit-1e-9){fit=loss;assignment=o}
     }
     var jump=0.0
     for(j in i until i+count-1)jump+=max(0.0,timeline[j]-.12)*1.1
     val sum=best[i+count]+.57+.60*fit+jump+(if(k in t.leaves)0.0 else .061)
     if(sum<best[i]-1e-9){best[i]=sum;plan[i]=k;placements[i]=assignment;ratios[i]=ar}
   }
   var i=0
   while(i<n){
      val k=plan[i];val own=checkNotNull(placements[i]);val ratio=checkNotNull(ratios[i])
      val p=BookPage(layout=PageLayout.EDITION,photos=own.indices.map{j->focus(order[i+own[j]],ratio[j])}.toMutableList())
      p.autoLeaf=k;b.pages+=p;i+=own.size
   }
   return Draft(b,family?.rgb())
 }
}

