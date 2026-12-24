
package studio.photoall.folio

import android.content.Context
import android.graphics.*
import org.json.JSONArray
import kotlin.math.*

data class FolioEdition(val id:String,val number:Int,val title:String,val example:String,val section:String,
 val image:String,val cover:Int,val ink:Int,val paper:Int,val leaves:List<String>,val font:String,
 val align:String,val binding:BookBinding,val tracking:Float,val die:String,val mark:String,
 val colors:IntArray,val m:FloatArray) {
 fun leaf(i:Int)=leaves[i % leaves.size]
 fun plate(w:Float,h:Float):Pair<RectF,RectF> {
    val heading=m[0]>=.197f && m[2]<.22f
    val x=w*m[3].coerceIn(.087f,.252f);val right=w*(1-m[1].coerceIn(.074f,.23f))
    val y=h*(if(heading) .242f else m[0].coerceIn(.096f,.177f))
    val bottom=h*(if(heading) min(.874f,1-m[2]*.77f) else min(.762f,1-m[2]))
    return RectF(x,y,right,bottom) to RectF(x,if(heading) .078f*h else bottom+.042f*h,right,(if(heading) .199f else .899f)*h)
 }
 fun specimen()=PhotoBook(id="specimen_$id",title=title,cover=BookPhoto(image="sample_"+image,id="cover_$id")).also { b ->
    b.installEdition(this,false)
    repeat(5) { ix -> b.pages+=BookPage(layout=PageLayout.EDITION,id="page_${id}_$ix",photos=MutableList(LeafRecipe.capacity(leaf(ix))) { j ->
      BookPhoto(image="sample_"+FolioCatalog.items[(number+ix*3+j)%FolioCatalog.items.size].image,id="ph_${id}_${ix}_$j") }) }
 }
}

object FolioCatalog {
 val sections=linkedMapOf("voyage" to "旅行","east" to "东方","earth" to "自然","keepsake" to "纪念",
   "quiet" to "日常","gallery" to "画册","urban" to "城市","graphic" to "实验")
 @Volatile var items:List<FolioEdition> = emptyList(); private set
 @Volatile private var mapped:Map<String,FolioEdition> = emptyMap()
 @Volatile var serif:Typeface=Typeface.SERIF; private set
 @Synchronized fun init(c:Context) {
    if(items.isNotEmpty()) return
    val a=JSONArray(c.assets.open("editions.json").bufferedReader().use { it.readText() })
    fun intColor(i:Int)=i or Color.BLACK
    val data=List(a.length()) { i ->
      val d=a.getJSONObject(i);val p=d.getJSONArray("plate");val colors=p.getJSONArray(2);val margins=p.getJSONArray(3);val leaves=d.getJSONArray("leaves")
      FolioEdition(d.getString("id"),d.getInt("number"),d.getString("title"),d.getString("example"),
       d.getString("section"),d.getString("image"),intColor(d.getInt("cover")),intColor(d.getInt("ink")),intColor(d.getInt("paper")),
       List(leaves.length()){leaves.getString(it)},d.getString("font"),d.getString("align"),BookBinding.ofRaw(d.getString("binding")),
       d.getDouble("tracking").toFloat(),p.getString(0),p.getString(1),IntArray(colors.length()){intColor(colors.getInt(it))},
       FloatArray(margins.length()){margins.getDouble(it).toFloat()})
    }
    require(data.size==44 && data.map{it.id}.toSet().size==44)
    runCatching {serif=Typeface.createFromAsset(c.assets,"SourceHanSerifCN-Medium.otf")}
    mapped=data.associateBy{it.id.lowercase()}
    items=data
 }
 fun get(id:String?)=id?.let{mapped[it.lowercase()]}
}

object LeafRecipe {
 val all="bleed window horizon float portrait cinema column island diptych sequence uneven slant negative stack hero proof cluster mosaic roundel folding scroll panorama ribbon letter pair memento".split(" ")
 fun capacity(k:String)=when(k) {
  "pair","memento","diptych","uneven","slant","negative","stack" -> 2
  "folding","ribbon","sequence","hero" -> 3
  "cluster" -> 4
  "mosaic" -> 5
  "proof" -> 6
  else -> 1
 }
 fun boxes(k:String,count:Int,right:Boolean,caption:Boolean):List<RectF> {
  if(count <= 0)return emptyList()
  if(count!=capacity(k))return when(count) {
   1->boxes("window",1,right,caption);2->boxes("stack",2,right,caption);3->boxes("hero",3,right,caption)
   else->PageLayout.GRID.frames(count,RectF(.072f,.083f,.928f,.845f),.016f)
  }
  fun f(x:Double,y:Double,w:Double,h:Double)=RectF(x.toFloat(),y.toFloat(),(x+w).toFloat(),(y+h).toFloat())
  return when(k) {
   "roundel" -> listOf(f(.158,.201,.684,.513))
   "folding" -> List(3){f(.107+it*.268,.139,.25,.62)}
   "scroll" -> listOf(f(if(right).258 else .198,.061,.544,.779))
   "panorama" -> listOf(f(0.0,.327,1.0,.428))
   "ribbon" -> listOf(f(.065,.086,.39,.327),f(.065,.433,.39,.327),f(.482,.086,.453,.674))
   "letter" -> listOf(f(.129,.19,.742,.453))
   "pair" -> listOf(f(.076,.122,.413,.452),f(.512,.362,.413,.452))
   "memento" -> listOf(f(.109,.073,.501,.308),f(.275,.45,.613,.36))
   "bleed" ->listOf(f(0.0,0.0,1.0,if(caption).837 else 1.0))
   "horizon" -> listOf(f(0.0,.204,1.0,.51))
   "float" -> listOf(f(.207,.211,.586,.48))
   "portrait" -> listOf(f(.14,.085,.72,.746))
   "cinema" ->listOf(f(0.0,.322,1.0,.314))
   "column" ->listOf(f(if(right).23 else 0.0,.05,.77,.78))
   "island" ->listOf(f(if(right).372 else .09,.304,.538,.32))
   "diptych" ->listOf(f(.06,.155,.431,.594),f(.509,.155,.431,.594))
   "sequence" ->List(3){f(.073,.063+it*.266,.854,.253)}
   "uneven" ->listOf(f(.062,.062,.876,.497),f(if(right).432 else .062,.578,.506,.265))
   "slant" ->listOf(f(.105,.076,.599,.358),f(.309,.473,.599,.358))
   "negative" ->listOf(f(0.0,.086,.483,.479),f(.517,.36,.483,.479))
   "stack" ->listOf(f(.106,.078,.788,.369),f(.106,.463,.788,.369))
   "hero" ->listOf(f(.071,.066,.858,.487),f(.071,.567,.42,.279),f(.509,.567,.42,.279))
   "proof" ->List(6){f(.067+(it%2)*.444,.073+(it/2)*.262,.422,.236)}
   "cluster"->List(4){f(.087+(it%2)*.425,.113+(it/2)*.369,.402,.341)}
   "mosaic"->listOf(f(.05,.051,.55,.482),f(.615,.051,.335,.235),f(.615,.298,.335,.235),f(.05,.546,.355,.302),f(.42,.546,.53,.302))
   else->listOf(f(.099,.171,.802,.609))
  }
 }
}

object FolioPlate {
 fun aperture(die:String,r:RectF):Path {
  val d=min(r.width(),r.height())
  return Path().apply {
    when(die) {
     "oval" -> addOval(r,Path.Direction.CW)
     "dome" -> addRoundRect(r,d*.064f,d*.064f,Path.Direction.CW)
     "leaf" -> addRoundRect(r,floatArrayOf(d*.32f,d*.32f,0f,0f,d*.32f,d*.32f,0f,0f),Path.Direction.CW)
     "arch" -> {moveTo(r.left,r.bottom);lineTo(r.left,r.top+d*.41f);cubicTo(r.left,r.top-d*.133f,r.right,r.top-d*.133f,r.right,r.top+d*.41f);lineTo(r.right,r.bottom);close()}
     "corner" -> {val c=d*.078f;moveTo(r.left+c,r.top);lineTo(r.right-c,r.top);lineTo(r.right,r.top+c);lineTo(r.right,r.bottom-c);lineTo(r.right-c,r.bottom);lineTo(r.left+c,r.bottom);lineTo(r.left,r.bottom-c);lineTo(r.left,r.top+c);close()}
     else ->addRect(r,Path.Direction.CW)
    }
  }
 }
 private fun alpha(c:Int,a:Float)=(c and 0xffffff) or ((255*a.coerceIn(0f,1f)).toInt() shl 24)
 fun apertureLines(c:Canvas,t:FolioEdition,r:RectF,w:Float,ink:Int) {
   val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeJoin=Paint.Join.ROUND}
   p.color=alpha(ink,.39f);p.strokeWidth=w*.0032f;c.drawPath(aperture(t.die,RectF(r).apply{inset(-w*.009f,-w*.009f)}),p)
   p.color=alpha(ink,.47f);p.strokeWidth=w*.0012f;c.drawPath(aperture(t.die,r),p)
 }
 fun print(c:Canvas,t:FolioEdition,r:RectF,w:Float,h:Float) {
   val cp=Paint(Paint.ANTI_ALIAS_FLAG); val heading=r.top<h*.20f
   val field=RectF(w*.025f,if(heading)h*.023f else r.top-w*.016f,w*.975f,if(heading)r.bottom+w*.018f else h*.91f)
   c.save();c.clipRect(field);c.clipOutPath(aperture(t.die,RectF(r).apply{inset(-w*.014f,-w*.014f)}))
   fun ink(i:Int,a:Float){cp.color=alpha(t.colors[i],a)}
   fun line(points:List<Pair<Float,Float>>,i:Int,a:Float,s:Float) {
     val path=Path();points.forEachIndexed{j,(x,y)->if(j==0)path.moveTo(x,y) else path.lineTo(x,y)}
     cp.style=Paint.Style.STROKE;cp.strokeWidth=w*s;ink(i,a);c.drawPath(path,cp);cp.style=Paint.Style.FILL
   }
   val left=t.m[3]>t.m[1];val anchor=w*(if(left).069f else .931f)
   when(t.mark) {
    "banks"->{repeat(11){n->val y=if(heading)r.top-h*.009f+n*h*.012f else r.bottom+n*h*.008f
      line((0..48).map{val q=it/48f;w*q to y+(sin(q*9-n*.39f)+sin(q*15+n*.21f)*.21f)*h*.016f},2+n%2,.42f,if(n%4==0).003f else .0014f)}
      ink(4,.9f);c.drawRect(anchor-w*.015f,r.centerY()+h*.16f,anchor+w*.015f,r.centerY()+h*.16f+w*.034f,cp)}
    "grid","poster"->{val x=if(left)w*.031f else r.right;val avail=if(left)r.left-w*.032f else w*.968f-r.right
     repeat(7){i->val l=x+avail*.18f;val y=r.top+r.height()*i/7f;val rw=avail*(.44f+.18f*(i%3));val rh=r.height()*(if(i%3==1).109f else .064f)
       ink(2+(i+1)%3,if(i%2==0).89f else .52f)
       if(t.mark=="grid")c.drawRect(l,y,l+rw,y+rh,cp)
       else c.drawPath(Path().apply{moveTo(l,y+rh);lineTo(l+rw/2,y);lineTo(l+rw,y+rh/2);close()},cp)}
     line(listOf((x+avail*.09f) to field.top,(x+avail*.09f) to field.bottom),1,.48f,.0023f)}
    "silver","contact"->{
     val rim=RectF(r).apply{inset(-w*.027f,-w*.027f)}
     cp.style=Paint.Style.STROKE;cp.strokeWidth=w*.0014f;ink(3,.52f);c.drawRect(rim,cp);cp.style=Paint.Style.FILL
     repeat(9){i->val y=rim.top+rim.height()*i/8f
       line(listOf((rim.left-w*.008f) to y,(rim.left+w*.009f) to y),1,.54f,if(i%4==0).0032f else .0012f)
       if(t.mark=="contact"){ink(4,if(i%3==0).66f else .26f);c.drawRect(rim.right+w*.011f,y-w*.007f,rim.right+w*.029f,y+w*.006f,cp)}
     }}
    "engrave","orbit"->{
     val orbit=t.mark=="orbit"
     repeat(if(orbit)9 else 6){i->
       val d=w*(.09f+i*.035f)
       val x=anchor+(if(orbit)(i%3-1)*w*.018f else 0f)
       val y=r.top+r.height()*(if(orbit).52f else .25f)
       cp.style=Paint.Style.STROKE;cp.strokeWidth=w*(if(i%3==0).0039f else .0016f)
       ink(2+i%3,if(i%2==0).75f else .41f)
       c.drawOval(x-d/2,y-d/2,x+d/2,y-d/2+d*(if(orbit)1f else 1.32f),cp)
     }
     cp.style=Paint.Style.FILL;ink(4,.77f)
     repeat(11){i->c.drawCircle(anchor,r.top+r.height()*(i+.5f)/11,w*(if(i%5==0).006f else .002f),cp)}
    }
    "stem"->{
      repeat(4){i->
        val y=r.top+r.height()*i/4;val x=if(i%2==0)anchor else w-anchor;val bend=if(x<w/2)1f else -1f
        val stem=Path().apply{moveTo(x,y+r.height()*.26f);cubicTo(x+bend*w*.056f,y+r.height()*.16f,x-bend*w*.032f,y+r.height()*.042f,x+bend*w*.041f,y-r.height()*.012f)}
        cp.style=Paint.Style.STROKE;cp.strokeWidth=w*.0022f;ink(2,.82f);c.drawPath(stem,cp);cp.style=Paint.Style.FILL
        repeat(7){j->val side=(j%2)*2-1;val ly=y+r.height()*j*.032f
         c.save();c.translate(x+side*w*.017f,ly);c.rotate(side*40.1f);ink(2+j%3,if(j%3==0).64f else .37f)
         c.drawOval(-w*.008f,-w*.011f,w*.008f,w*.029f,cp);c.restore()}
      }
    }
    else->{
      var seed=((t.m[0]+t.m[1])*1000).toInt()
      fun rand():Float{seed=1664525*seed+1013904223;return (seed ushr 8)/16777216f}
      repeat(134){i->
        val x=field.left+rand()*field.width();val y=field.top+rand()*field.height();val d=w*(.017f+rand()*.071f)
        c.save();c.translate(x,y);c.rotate((rand()*1.2f-.6f)*57.29578f);ink(2+i%3,.065f+rand()*.24f)
        c.drawOval(-d/2,-d*.08f,d/2,d*.08f,cp);c.restore()
      }
    }
   }
   c.restore()
 }
 fun pressDetail(c:Canvas,t:FolioEdition,r:RectF,caption:RectF,w:Float,h:Float) {
   val field=RectF(w*.036f,h*.033f,w*.964f,h*.922f)
   c.save();c.clipRect(field);c.clipOutPath(aperture(t.die,RectF(r).apply{inset(-w*.022f,-w*.017f)}))
   c.clipOutRect(RectF(caption).apply{inset(-w*.016f,-w*.015f)})
   val left=r.left>w-r.right
   val x=(if(left)field.left+r.left else field.right+r.right)*.5f
   val width=max(w*.036f,if(left)r.left-field.left else field.right-r.right)
   val sign=if(left)1f else -1f
   var seed=t.number*311+57
   fun rand():Float{seed=1664525*seed+1013904223;return ((seed ushr 9) and 0x7fff)/32768f}
   val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
   fun stroke(path:Path,i:Int,a:Float,g:Float){p.style=Paint.Style.STROKE;p.strokeWidth=max(.28f,w*g);p.color=alpha(t.colors[i],a);c.drawPath(path,p);p.style=Paint.Style.FILL}
   fun line(a:Float,b:Float,ex:Float,ey:Float,i:Int,alpha:Float,g:Float){stroke(Path().apply{moveTo(a,b);lineTo(ex,ey)},i,alpha,g)}
   when(t.mark){
    "banks","silver"->{
     val top=r.top>h*.18f;val y=if(top)r.top-w*.028f else r.bottom+w*.027f
     repeat(6){k->val line=Path();for(i in 0..48){val j=i/48f;val curve=sin(j*9+k*.42f+(t.number%4)*.47f)+sin(j*17-k*.61f)*.21f
       val xx=w*(.05f+j*.90f);val yy=y+(if(top)-1 else 1)*w*(.012f*k+.018f*curve)
       if(i==0)line.moveTo(xx,yy)else line.lineTo(xx,yy)
     };stroke(line,2+k%2,if(k%3==0).46f else .24f,.0011f)}
    }
    "grid"->{val n=if(t.number==44)7 else 4;repeat(n){i->val y=r.top+r.height()*i/n;val l=x-sign*width*(.38f-rand()*.25f)
     p.color=alpha(t.colors[2+i%3],(if(t.number==44).40f else .23f)+rand()*.22f)
     c.drawRect(l,y,l+width*(.34f+rand()*.63f),y+r.height()*(.026f+rand()*.052f),p)
     line(x-width*.47f,y,x+width*.48f,y,1,.25f,.00075f)
    }}
    "poster"->repeat(9){i->val y=r.top+i*r.height()/9;stroke(Path().apply{moveTo(x-sign*width*.34f,y+.015f*w);lineTo(x+sign*width*.25f,y-.021f*w);lineTo(x+sign*width*.42f,y+.021f*w);close()},2+i%3,.29f+.06f*(i%3),.001f)}
    "contact"->repeat(19){i->val xx=r.left+i*r.width()/18;val y=r.bottom+w*.026f;line(xx,y,xx,y+w*(if(i%3==0).026f else .012f),if(i%3==0)4 else 2,.43f,.0013f)}
    "engrave"->if(t.number==39){
      repeat(4){j->val y=r.top+h*.055f+j*r.height()*.23f
       repeat(4){k->val rad=w*(.012f+k*.009f);val path=Path()
        for(i in 0..8){val a=i*PI/4+k*.12;val xx=x+cos(a).toFloat()*rad;val yy=y+sin(a).toFloat()*rad
             if(i==0)path.moveTo(xx,yy)else path.lineTo(xx,yy)}
        stroke(path,if(k%2==0)2 else 4,.33f,.0015f)}
       line(x,y+w*.038f,x,y+w*.12f,3,.55f,.0013f)
      }
     }else repeat(7){i->val y=r.top+r.height()*(.10f+.10f*i)
       stroke(Path().apply{moveTo(x-sign*width*.27f,y);cubicTo(x+sign*width*.21f,y+w*.018f,x-sign*width*.15f,y+w*.076f,x+sign*width*.44f,y+w*.042f)},
          2+i%3,if(t.number==43).58f else .39f,.0013f)}
    "orbit"->repeat(if(t.number==41)88 else 26){i->val xx=x+(rand()-.5f)*width;val y=r.top+r.height()*rand();val d=w*(.0016f+rand()*.010f)
       p.color=alpha(t.colors[i%3+2],.31f+rand()*.39f)
       if(t.number==41){c.save();c.translate(xx,y);c.rotate((rand()-.5f)*80.2f);c.drawRect(-d/2,-d/2,d/2,-d/2+d*(.6f+rand()),p);c.restore()} else c.drawCircle(xx,y,d/2,p)}
    "stem"->repeat(3){j->val y=r.top+r.height()*(.11f+j*.27f)
       stroke(Path().apply{moveTo(x-sign*width*.33f,y+r.height()*.24f);quadTo(x+sign*width*.39f,y+r.height()*.08f,x+sign*width*.36f,y)},if(t.number==38)1 else 3,.51f,.0012f)
       repeat(7){i->val f=i/7f;val q=if(i%2==0)1f else -1f
          line(x+sign*width*(.30f-.64f*f*f),y+f*r.height()*.24f,x+q*width*(.16f+.19f*f),y+f*r.height()*.24f-w*(.012f+.02f*f),if(t.number==38)1 else 2,.37f,.001f)}}
    else->repeat(46){i->val xx=x+(rand()-.5f)*width;val y=r.top+rand()*r.height();val length=w*(.006f+rand()*.028f)
       line(xx,y,xx+length,y+length*.33f,i%3+2,.11f+rand()*.14f,.0013f)}
   }
   c.restore()
 }
}

