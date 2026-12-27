package com.nuvio.app.features.downloads
fun main() {
    fun title(file: String, expected: String) {
        check(LocalMediaParser.parse(file).cleanTitle == expected) { "$file -> ${LocalMediaParser.parse(file)}; expected $expected" }
    }
    title("The Polar Express_mxgffccd_5.mp4", "The Polar Express")
    val ep=LocalMediaParser.parse("Scam 2003 S01E03 The Audacity_mxgffccd_6.mkv")
    check(ep.cleanTitle=="Scam 2003" && ep.seasonNumber==1 && ep.episodeNumber==3 && ep.episodeTitle=="The Audacity")
    title("Blade Runner 2049.mkv","Blade Runner 2049")
    title("1917.mp4","1917")
    title("2001 A Space Odyssey.mp4","2001 A Space Odyssey")
    title("The Web.mp4","The Web")
    title("Part 2.mp4","Part 2")
    title("Movie mxgffccd 5.mp4","Movie mxgffccd 5")
    title("Movie_aaaaaaaa_5.mp4","Movie aaaaaaaa 5")
    title("Movie_mxgffccd_0.mp4","Movie mxgffccd 0")
    title("Movie_mxgffccd_5_extra.mp4","Movie mxgffccd 5 extra")
    title("The Web of Life.mp4","The Web of Life")
    title("Scam 2003.mp4","Scam 2003")
    val otherEpisode = LocalMediaParser.parse("Scam 2003 S02E10 The Last Part_mxgffccd_2.mkv")
    check(otherEpisode.cleanTitle == "Scam 2003" && otherEpisode.seasonNumber == 2 &&
        otherEpisode.episodeNumber == 10 && otherEpisode.episodeTitle == "The Last Part")
    check(LocalMediaParser.parse("Dune (1984).mkv").year==1984)
    check(LocalMediaParser.parse("Dune (2021).mkv").year==2021)
    val candidates=listOf(LocalMatchCandidate("tt100","Scam 1992",2020,"series"),
        LocalMatchCandidate("tt200","Scam 2003",2023,"series"),
        LocalMatchCandidate("tt300","Dune",1984,"movie"),
        LocalMatchCandidate("tt400","Dune",2021,"movie"),
        LocalMatchCandidate("tt500","Dune",2021,"series"),
        LocalMatchCandidate("tt600","The Polar Express",2004,"movie"))
    check(chooseLocalMatch("Scam 2003",null,"series",candidates)?.id=="tt200")
    check(chooseLocalMatch("Scam 2010",null,"series",candidates)==null)
    check(chooseLocalMatch("Dune",null,"movie",candidates)==null)
    check(chooseLocalMatch("Dune",1984,"movie",candidates)?.id=="tt300")
    check(chooseLocalMatch("Dune",2021,"movie",candidates)?.id=="tt400")
    check(chooseLocalMatch("The Polar Express",2004,"movie",candidates)?.id=="tt600")
    check(chooseLocalMatch("The Polar Express",2004,"series",candidates)==null)
    println("Local media parser and conservative metadata matching regressions passed")
}
