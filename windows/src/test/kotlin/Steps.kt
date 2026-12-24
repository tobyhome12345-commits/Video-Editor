import com.skygrade.app.engine.*
import com.skygrade.app.grade.*
import java.io.File
fun main(args: Array<String>) {
    var t = System.nanoTime()
    fun say(s: String) { println("${(System.nanoTime() - t) / 1_000_000} ms  $s") }
    val p = ClipPlayer(File(args[0]), GradeSettings(), object : ClipPlayer.Events {
        override fun onInfo(player: ClipPlayer, info: VideoInfo, graphics: String) = say("info")
        override fun onPicture(player: ClipPlayer, picture: Picture) = say("picture ${player.shownUs}")
        override fun onChange(player: ClipPlayer) {}
        override fun onError(player: ClipPlayer, error: Exception) { error.printStackTrace() }
    }, 0, true)
    p.setView(1165, 656)
    Thread.sleep(1500); say("pause"); p.pause(); Thread.sleep(1800)
    for (way in listOf(true, true, false, false)) { say("step $way"); p.step(way); Thread.sleep(300) }
    Thread.sleep(1500); say("three"); repeat(3) { p.step(true) }; Thread.sleep(1000)
    say("seek"); p.seekTo(3_000_000); Thread.sleep(1500); say("end"); p.seekTo(5_990_000); Thread.sleep(1500)
    p.close(); say("closed")
}
