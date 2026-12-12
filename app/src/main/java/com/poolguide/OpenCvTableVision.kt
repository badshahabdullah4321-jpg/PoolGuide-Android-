package com.poolguide

import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Color-independent table quadrilateral and ball detector on a downsampled RGBA frame.
 * Six pocket coordinates are geometry estimates from the table, not confirmed dark-hole detections. */
class OpenCvTableVision {
 var lastFailureReason: String = "Not processed yet"; private set
 data class P(val x:Float,val y:Float)
 data class Ball(val center:P,val radius:Float,val brightness:Double,val whiteScore:Float,val hue:Double=0.0,val saturation:Double=0.0,val fillContrast:Double=0.0)
 data class Result(val corners:List<P>,val balls:List<Ball>,val pockets:List<P>,val cueBall:Ball?,val cueLineAngle:Double?,val cueLineConfidence:Float,val pocketConfidence:List<Float>)
 fun containsNormalized(corners:List<P>,x:Float,y:Float):Boolean {
  if(corners.size!=4||!x.isFinite()||!y.isFinite())return false
  var inside=false;var j=corners.size-1
  for(i in corners.indices){val a=corners[i];val b=corners[j]
   if((a.y>y)!=(b.y>y)&&x<(b.x-a.x)*(y-a.y)/(b.y-a.y+1e-9f)+a.x)inside=!inside
   j=i
  };return inside
 }
 fun detect(bytes:ByteArray,w:Int,h:Int):Result? {
  lastFailureReason=""
  if(w<64||h<64||bytes.size!=w*h*4){lastFailureReason="Invalid frame dimensions or RGBA buffer";return null}
  val src=Mat(h,w,CvType.CV_8UC4);val rgb=Mat();val gray=Mat();val hsv=Mat();val hue=Mat();val saturation=Mat();val enhanced=Mat();val blur=Mat();val rawBlur=Mat();val rawEdges=Mat();val edges=Mat();val input=Mat();val hierarchy=Mat()
  try {
   src.put(0,0,bytes)
   Imgproc.cvtColor(src,gray,Imgproc.COLOR_RGBA2GRAY)
   Imgproc.cvtColor(src,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
   Core.extractChannel(hsv,hue,0);Core.extractChannel(hsv,saturation,1)
   // Normalize luminance for compressed or low-contrast game rails.
   // Retry with lower Canny thresholds when the initial edge map is nearly empty.
   Imgproc.equalizeHist(gray,enhanced)
   Imgproc.GaussianBlur(enhanced,blur,Size(5.0,5.0),1.2)
   // Histogram equalization can flatten a simple scene with only a few colours.
   // Preserve the original luminance edges as a second independent edge map.
   Imgproc.GaussianBlur(gray,rawBlur,Size(5.0,5.0),1.2)
   Imgproc.Canny(blur,edges,30.0,90.0)
   Imgproc.Canny(rawBlur,rawEdges,30.0,90.0)
   Core.bitwise_or(edges,rawEdges,edges)
   var edgePixels=Core.countNonZero(edges)
   if(edgePixels<max(30,(w.toLong()*h/2500L).toInt())){
    Imgproc.Canny(blur,edges,12.0,36.0)
    Imgproc.Canny(rawBlur,rawEdges,12.0,36.0)
    Core.bitwise_or(edges,rawEdges,edges)
    edgePixels=Core.countNonZero(edges)
   }
   if(edgePixels>0){
    val kernel=Imgproc.getStructuringElement(Imgproc.MORPH_RECT,Size(3.0,3.0))
    Imgproc.morphologyEx(edges,edges,Imgproc.MORPH_CLOSE,kernel)
    kernel.release()
   }
   edges.copyTo(input)
   val contours=ArrayList<MatOfPoint>();Imgproc.findContours(input,contours,hierarchy,Imgproc.RETR_LIST,Imgproc.CHAIN_APPROX_SIMPLE)
   val contourQuad=findQuad(contours,w,h)
   val quad=contourQuad ?: findQuadFromLines(edges,w,h)
   if(contourQuad==null && quad!=null) lastQuadDiagnostic="Contour fallback: table estimated from four supported rail lines"
   if(quad==null){
    val mm=Core.minMaxLoc(gray)
    lastFailureReason=lastQuadDiagnostic+"; edge pixels="+edgePixels+"; grayscale="+mm.minVal.toInt()+".."+mm.maxVal.toInt()
   }
   contours.forEach{it.release()}
   if(quad==null)return null
   val mask=Mat.zeros(h,w,CvType.CV_8UC1);val polygon=MatOfPoint(*quad.toTypedArray())
   Imgproc.fillConvexPoly(mask,polygon,Scalar(255.0));val roi=Mat();gray.copyTo(roi,mask)
   val tableW=(dist(quad[0],quad[1])+dist(quad[3],quad[2]))/2
   val minR=max(3,(tableW*.008).toInt());val maxR=max(minR+3,(tableW*.038).toInt())
   // A single grayscale Hough pass misses coloured balls on similarly bright
   // or grey felt. Propose circles independently from luminance, hue and
   // saturation, then validate each candidate against its filled centre and
   // local table background. This keeps white-ball detection and coloured-ball
   // detection independent of the table theme.
   val circleProposals=ArrayList<Triple<Double,Double,Double>>()
   fun collectCircles(channel:Mat,maskRoi:Mat?=null){
    val channelInput=maskRoi ?: Mat().also { channel.copyTo(it,mask) }
    val channelCircles=Mat()
    try{
     Imgproc.HoughCircles(channelInput,channelCircles,Imgproc.HOUGH_GRADIENT,1.2,max(7.0,minR*1.45),100.0,16.0,minR,maxR)
     for(i in 0 until channelCircles.cols()){
      val v=channelCircles.get(0,i)?:continue
      if(v.size>=3)circleProposals.add(Triple(v[0],v[1],v[2]))
     }
    }finally{
     if(maskRoi==null)channelInput.release()
     channelCircles.release()
    }
   }
   collectCircles(gray,roi)
   collectCircles(hue)
   collectCircles(saturation)
   val found=ArrayList<Ball>()
   for((x,y,r) in circleProposals){
    if(!inside(quad,x,y))continue
    val x0=max(0,(x-r).toInt());val y0=max(0,(y-r).toInt())
    val x1=min(w,(x+r).toInt()+1);val y1=min(h,(y+r).toInt()+1)
    val rect=Rect(x0,y0,max(1,x1-x0),max(1,y1-y0))
    val grayPatch=gray.submat(rect);val hsvPatch=hsv.submat(rect)
    val diskMask=Mat.zeros(rect.height,rect.width,CvType.CV_8UC1)
    Imgproc.circle(diskMask,Point(x-x0,y-y0),max(1,(r*.72).toInt()),Scalar(255.0),-1)
    val grayMean=Core.mean(grayPatch,diskMask).`val`[0]
    val hsvMean=Core.mean(hsvPatch,diskMask).`val`
    // A hollow aiming ring can look like a ball to HoughCircles. Compare the
    // candidate's filled centre with the surrounding table sampled outside its rim.
    val bgHue=ArrayList<Double>();val bgSat=ArrayList<Double>();val bgValue=ArrayList<Double>()
    for(k in 0 until 16){
     val angle=2.0*Math.PI*k/16.0
     val bx=(x+cos(angle)*r*1.25).toInt();val by=(y+sin(angle)*r*1.25).toInt()
     if(bx !in 0 until w||by !in 0 until h)continue
     val sample=hsv.get(by,bx)?:continue
     if(sample.size>=3){bgHue.add(sample[0]);bgSat.add(sample[1]);bgValue.add(sample[2])}
    }
    fun median(values:List<Double>,fallback:Double):Double =
     if(values.size<8)fallback else values.sorted()[values.size/2]
    val backgroundHue=median(bgHue,hsvMean[0])
    val backgroundSat=median(bgSat,hsvMean[1])
    val backgroundValue=median(bgValue,hsvMean[2])
    val rawHueDifference=abs(hsvMean[0]-backgroundHue)%180.0
    val hueDifference=min(rawHueDifference,180.0-rawHueDifference)
    val hueContrast=if(hsvMean[1]>40.0&&backgroundSat>40.0)hueDifference*0.25 else 0.0
    val fillContrast=abs(hsvMean[1]-backgroundSat)*0.45+
     abs(hsvMean[2]-backgroundValue)*0.55+hueContrast
    val whiteScore=CueBallClassifier.whiteScore(hsvMean[1],hsvMean[2])
    grayPatch.release();hsvPatch.release();diskMask.release()
    // A ring marker has almost no filled-centre contrast against the table.
    if(bgHue.size<8||fillContrast<6.0)continue
    // Only reject a candidate almost exactly at a pocket centre after its
    // filled-ball appearance has been checked. A wider exclusion zone was
    // hiding legitimate balls waiting at the pocket mouth.
    if(nearPocket(quad,x,y,maxR*0.30))continue
    found.add(Ball(P((x/w).toFloat(),(y/h).toFloat()),(r/w).toFloat(),grayMean,whiteScore,hsvMean[0],hsvMean[1],fillContrast))
   }
   val balls=ArrayList<Ball>()
   for(b in found.sortedByDescending{it.brightness})if(balls.none{hypot(((it.center.x-b.center.x)*w).toDouble(),((it.center.y-b.center.y)*h).toDouble())<max(it.radius,b.radius)*w*1.5})balls.add(b)
   val cue=balls.filter{CueBallClassifier.isCueBall(it.whiteScore,it.brightness,it.fillContrast)}.maxByOrNull{it.whiteScore}
   fun mid(a:Point,b:Point)=Point((a.x+b.x)/2,(a.y+b.y)/2)
   val pocketLocations=listOf(quad[0],mid(quad[0],quad[1]),quad[1],quad[2],mid(quad[2],quad[3]),quad[3])
   val pocketDetections=pocketLocations.map { expected ->
    val pr=max(6,(minR*4.0).toInt())
    var total=0;var dark=0;var weightSum=0.0;var weightedX=0.0;var weightedY=0.0
    for(py in max(0,(expected.y-pr).toInt())..min(h-1,(expected.y+pr).toInt())){
     for(px in max(0,(expected.x-pr).toInt())..min(w-1,(expected.x+pr).toInt())){
      val ox=px-expected.x;val oy=py-expected.y
      if(ox*ox+oy*oy>pr.toDouble()*pr.toDouble())continue
      // Only count pixels on the playing-area side of the table boundary.
      // Otherwise the dark screen/background outside a corner looks like a pocket.
      if(!inside(quad,px.toDouble(),py.toDouble()))continue
      val value=gray.get(py,px)?.getOrNull(0)?:continue
      total++
      if(value<75.0){
       dark++;val weight=(75.0-value)/75.0
       weightSum+=weight;weightedX+=px*weight;weightedY+=py*weight
      }
     }
    }
    var minDarkX=Int.MAX_VALUE;var maxDarkX=Int.MIN_VALUE
    var minDarkY=Int.MAX_VALUE;var maxDarkY=Int.MIN_VALUE
    if(dark>0){
     for(py in max(0,(expected.y-pr).toInt())..min(h-1,(expected.y+pr).toInt())){
      for(px in max(0,(expected.x-pr).toInt())..min(w-1,(expected.x+pr).toInt())){
       val ox=px-expected.x;val oy=py-expected.y
       if(ox*ox+oy*oy>pr.toDouble()*pr.toDouble())continue
       if(!inside(quad,px.toDouble(),py.toDouble()))continue
       if((gray.get(py,px)?.getOrNull(0)?:255.0)<75.0){
        minDarkX=min(minDarkX,px);maxDarkX=max(maxDarkX,px)
        minDarkY=min(minDarkY,py);maxDarkY=max(maxDarkY,py)
       }
      }
     }
    }
    val boxW=if(dark>0)max(1,maxDarkX-minDarkX+1) else 1
    val boxH=if(dark>0)max(1,maxDarkY-minDarkY+1) else 1
    val compactness=if(dark>0)(dark.toFloat()/(boxW*boxH)).coerceIn(0f,1f) else 0f
    val aspect=boxW.toFloat()/boxH.toFloat()
    val aspectScore=if(aspect in 0.40f..2.50f)1f else 0.35f
    val darkCoverage=if(total>0)(dark.toFloat()/total).coerceIn(0f,1f) else 0f
    val sampleScore=(dark/8f).coerceIn(0f,1f)
    val confidence=(darkCoverage*0.55f+compactness*0.30f+aspectScore*0.15f)*sampleScore
    val localized=if(dark>=4&&weightSum>0.0&&confidence>=0.18f){
     val cx=(weightedX/weightSum).coerceIn(expected.x-pr*0.7,expected.x+pr*0.7)
     val cy=(weightedY/weightSum).coerceIn(expected.y-pr*0.7,expected.y+pr*0.7)
     Point(cx,cy)
    }else expected
    localized to confidence
   }
   val pockets=pocketDetections.map{P((it.first.x/w).toFloat(),(it.first.y/h).toFloat())}
   val pocketConfidence=pocketDetections.map{it.second}
   val line=cue?.let{cueLine(edges,it.center,it.radius*w,w,h,tableW)}
   val result=Result(quad.map{P((it.x/w).toFloat(),(it.y/h).toFloat())},balls,pockets,cue,line?.first,line?.second ?: 0f,pocketConfidence)
   mask.release();polygon.release();roi.release();return result
  }finally{src.release();rgb.release();gray.release();hsv.release();hue.release();saturation.release();enhanced.release();blur.release();rawBlur.release();rawEdges.release();edges.release();input.release();hierarchy.release()}
 }
 private fun nearPocket(q:List<Point>,x:Double,y:Double,radius:Double):Boolean {
  fun mid(a:Point,b:Point)=Point((a.x+b.x)/2,(a.y+b.y)/2)
  val expected=listOf(q[0],mid(q[0],q[1]),q[1],q[2],mid(q[2],q[3]),q[3])
  return expected.any { hypot(it.x-x,it.y-y)<radius }
 }

 private var lastQuadDiagnostic: String = "No quadrilateral candidate"
 private fun findQuad(cs:List<MatOfPoint>,w:Int,h:Int):List<Point>?{
  var best:List<Point>?=null;var bestScore=0.0;var largestArea=0.0;var sizeCandidates=0
  val minArea=w.toDouble()*h*.035
  for(c in cs){
   val area=abs(Imgproc.contourArea(c));largestArea=max(largestArea,area)
   if(area<minArea||area>w.toDouble()*h*.97)continue
   val curve=MatOfPoint2f(*c.toArray())
   val perimeter=Imgproc.arcLength(curve,true)
   for(epsilon in doubleArrayOf(.012,.018,.025,.035,.045,.060)){
    val approx=MatOfPoint2f()
    Imgproc.approxPolyDP(curve,approx,perimeter*epsilon,true)
    val p=approx.toArray().toList();approx.release()
    if(p.size!=4||!convex(p))continue
    var q=order(p)
    var tw=(dist(q[0],q[1])+dist(q[3],q[2]))/2
    var th=(dist(q[0],q[3])+dist(q[1],q[2]))/2
    // A portrait phone can show the pool table rotated 90 degrees.
    // Rotate the corner sequence so the long physical table axis is canonical X.
    if(tw<th){q=listOf(q[1],q[2],q[3],q[0]);val swap=tw;tw=th;th=swap}
    val ratio=tw/th
    if(ratio !in 1.45..2.90||tw<w*.24||th<min(h*.075,w*.10))continue
    sizeCandidates++
    val ratioScore=1.0-abs(ratio-2.0)/1.0
    val score=area*(0.65+0.35*ratioScore.coerceIn(0.0,1.0))
    if(score>bestScore){bestScore=score;best=q}
   }
   curve.release()
  }
  lastQuadDiagnostic=if(best==null)
   "No table quadrilateral (contours=${cs.size}, largest edge area=${(largestArea/(w.toDouble()*h)*100).toInt()}%, plausible-size quads=$sizeCandidates)"
   else ""
  return best
 }

 /** Fallback for gameplay frames where rails are visible as separate line segments
  * but do not form one closed contour. Four supported rail lines are intersected;
  * geometry remains bounded and the temporal gate still has to confirm stability. */
 private fun findQuadFromLines(edges:Mat,w:Int,h:Int):List<Point>?{
  data class Rail(val a:Double,val b:Double,val c:Double,val angle:Double,val length:Double)
  data class PairRails(val first:Rail,val second:Rail,val separation:Double,val support:Double)
  val raw=Mat()
  try{
   Imgproc.HoughLinesP(edges,raw,1.0,Math.PI/180.0,35,
    max(24.0,min(w,h)*0.13),max(6.0,min(w,h)*0.035))
   val rails=ArrayList<Rail>()
   for(i in 0 until raw.rows()){
    val v=raw.get(i,0)?:continue
    if(v.size<4)continue
    val dx=v[2]-v[0];val dy=v[3]-v[1];val length=hypot(dx,dy)
    if(length<min(w,h)*0.13)continue
    var a=dy/length;var b=-dx/length;var c=-(a*v[0]+b*v[1])
    if(a<0.0||(abs(a)<1e-9&&b<0.0)){a=-a;b=-b;c=-c}
    var angle=atan2(-a,b)
    while(angle<0.0)angle+=Math.PI
    while(angle>=Math.PI)angle-=Math.PI
    rails.add(Rail(a,b,c,angle,length))
   }
   val selected=rails.sortedByDescending{it.length}.take(28)
   if(selected.size<4)return null
   val pairs=ArrayList<PairRails>()
   for(i in 0 until selected.size)for(j in i+1 until selected.size){
    val x=selected[i];val y=selected[j]
    val delta=abs(x.angle-y.angle).let{min(it,Math.PI-it)}
    if(delta>Math.toRadians(12.0))continue
    val separation=abs(x.c-y.c)
    if(separation<min(w,h)*0.10)continue
    pairs.add(PairRails(x,y,separation,min(x.length,y.length)))
   }
   if(pairs.size<2)return null
   var best:List<Point>?=null;var bestScore=Double.NEGATIVE_INFINITY
   for(i in 0 until pairs.size)for(j in i+1 until pairs.size){
    val p=pairs[i];val q=pairs[j]
    if(p.first===q.first||p.first===q.second||p.second===q.first||p.second===q.second)continue
    val angle=abs(p.first.angle-q.first.angle).let{min(it,Math.PI-it)}
    if(angle !in Math.toRadians(55.0)..Math.toRadians(125.0))continue
    fun intersect(r1:Rail,r2:Rail):Point?{
     val det=r1.a*r2.b-r2.a*r1.b
     if(abs(det)<1e-6)return null
     val x=(r1.b*r2.c-r2.b*r1.c)/det
     val y=(r2.a*r1.c-r1.a*r2.c)/det
     if(!x.isFinite()||!y.isFinite())return null
     return Point(x,y)
    }
    val pts=listOf(
     intersect(p.first,q.first),intersect(p.first,q.second),
     intersect(p.second,q.second),intersect(p.second,q.first)
    )
    if(pts.any{it==null})continue
    var quad=order(pts.filterNotNull())
    if(!convex(quad))continue
    if(quad.any{it.x < -w*.04||it.x>w*1.04||it.y < -h*.04||it.y>h*1.04})continue
    var signedArea=0.0
    for(k in quad.indices){val a=quad[k];val b=quad[(k+1)%quad.size];signedArea+=a.x*b.y-b.x*a.y}
    val area=abs(signedArea)*0.5
    if(area<w.toDouble()*h*.035||area>w.toDouble()*h*.94)continue
    val widths=listOf(dist(quad[0],quad[1]),dist(quad[3],quad[2]))
    val heights=listOf(dist(quad[0],quad[3]),dist(quad[1],quad[2]))
    val longSide=max(widths.average(),heights.average())
    val shortSide=min(widths.average(),heights.average())
    if(longSide<min(w,h)*0.24||shortSide<min(w,h)*0.09)continue
    val ratio=longSide/max(1.0,shortSide)
    if(ratio !in 1.20..3.60)continue
    val frameCoverage=(area/(w.toDouble()*h)).coerceIn(0.0,1.0)
    val lineSupport=((p.first.length+p.second.length+q.first.length+q.second.length)/(2.0*(longSide+shortSide))).coerceIn(0.0,1.0)
    val ratioPrior=(1.0-abs(ratio-2.0)/2.0).coerceIn(0.0,1.0)
    val score=frameCoverage*(0.55+0.30*lineSupport+0.15*ratioPrior)
    if(score>bestScore){bestScore=score;best=quad}
   }
   return best
  }finally{raw.release()}
 }
 private fun order(p:List<Point>):List<Point>{
  val cx=p.map{it.x}.average();val cy=p.map{it.y}.average();val s=p.sortedBy{atan2(it.y-cy,it.x-cx)}
  val k=s.indices.minBy{s[it].x+s[it].y};val r=s.drop(k)+s.take(k)
  return if(r[1].x>r[3].x)r else listOf(r[0],r[3],r[2],r[1])
 }
 private fun convex(p:List<Point>):Boolean{var sign=0;for(i in 0..3){val a=p[i];val b=p[(i+1)%4];val c=p[(i+2)%4];val z=(b.x-a.x)*(c.y-b.y)-(b.y-a.y)*(c.x-b.x);if(abs(z)<1)return false;val s=if(z>0)1 else -1;if(sign!=0&&sign!=s)return false;sign=s};return true}
 private fun inside(p:List<Point>,x:Double,y:Double):Boolean{var yes=false;var j=p.size-1;for(i in p.indices){val a=p[i];val b=p[j];if((a.y>y)!=(b.y>y)&&x<(b.x-a.x)*(y-a.y)/(b.y-a.y+1e-9)+a.x)yes=!yes;j=i};return yes}
 private fun cueLine(edges:Mat,cue:P,cueRadius:Float,w:Int,h:Int,tableW:Double):Pair<Double,Float>?{
  val cx=cue.x*w;val cy=cue.y*h
  val radius=max(3.0,cueRadius.toDouble())
  val roiRadius=max(24,(tableW*.25).toInt())
  val x0=max(0,(cx-roiRadius).toInt());val y0=max(0,(cy-roiRadius).toInt())
  val rw=min(w-x0,2*roiRadius);val rh=min(h-y0,2*roiRadius)
  if(rw<8||rh<8)return null
  val roi=edges.submat(Rect(x0,y0,rw,rh));val lines=Mat()
  try{
   Imgproc.HoughLinesP(roi,lines,1.0,Math.PI/180,32,max(18.0,tableW*.075),max(3.0,tableW*.012))
   var bestAngle:Double?=null;var bestScore=Double.NEGATIVE_INFINITY;var bestConfidence=0f
   for(i in 0 until lines.rows()){
    val v=lines.get(i,0)?:continue;if(v.size<4)continue
    val x1=v[0]+x0;val y1=v[1]+y0;val x2=v[2]+x0;val y2=v[3]+y0
    val dx=x2-x1;val dy=y2-y1;val length=hypot(dx,dy);if(length<tableW*.075)continue
    val d1=hypot(x1-cx,y1-cy);val d2=hypot(x2-cx,y2-cy)
    val nearGap=min(d1,d2);val farGap=max(d1,d2)
    if(nearGap<radius*.55||nearGap>radius*3.5||farGap<tableW*.10)continue
    val perpendicular=abs(dx*(cy-y1)-(cx-x1)*dy)/length
    if(perpendicular>radius*2.0)continue
    val nearX:Double;val nearY:Double;val farX:Double;val farY:Double
    if(d1<d2){nearX=x1;nearY=y1;farX=x2;farY=y2}else{nearX=x2;nearY=y2;farX=x1;farY=y1}
    val radialFit=(1.0-perpendicular/(radius*2.0)).coerceIn(0.0,1.0)
    val gapFit=(1.0-nearGap/(radius*3.5)).coerceIn(0.0,1.0)
    val lengthFit=(length/(tableW*.24)).coerceIn(0.0,1.0)
    val confidence=(0.55*lengthFit+0.25*gapFit+0.20*radialFit).toFloat().coerceIn(0f,1f)
    val score=length*radialFit*gapFit
    if(score>bestScore){bestScore=score;bestConfidence=confidence
     bestAngle=Math.toDegrees(atan2(nearY-farY,nearX-farX))
    }
   }
   return bestAngle?.let{it to bestConfidence}
  }finally{roi.release();lines.release()}
 }
 private fun dist(a:Point,b:Point)=hypot(a.x-b.x,a.y-b.y)
}