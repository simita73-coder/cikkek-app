// Az alap kategória-lista (v1.21). Az első megnyitáskor ebből készül a Norbi/Cikkek/kategoriak.txt; onnantól
// az a fájl számít, és csak a felhasználó módosítja (⚙️ 🗂 Kategória fül). A natív rész (Kategoria.java) is azt olvassa.
export const ALAP_KATEGORIAK = `# Cikkek – kategóriák. Egy cikk legfeljebb 3-at kap, és csak ebből a listából. A listát csak te bővíted, az AI nem.
#   csoport: csak a csoportosításhoz (a listában egymás alá kerülnek)
#   leírás: egy mondat, mi tartozik ide – az AI is ezt kapja meg
#   kulcsszavak: vesszővel. Alap: a szó eleje („régész” → régészet, régészek) · =rák: csak a teljes szó ·
#                *háború: a szó belsejében is (világháború) · /sport vagy valami.hu: a webcímben ·
#                ?orosz: gyenge szó, csak akkor számít, ha más kategória nem illik rá
#   tartalék: igen – csak akkor kapja meg a cikk, ha más kategória nem illik rá
#   döntés: kell | nem | vegyes – a te döntésed az egész témáról (kell: nem törlődik és az AI sem kapja meg · nem: ingyen törlésre
#           javasolható · vegyes: cikkenként az AI dönt). Csak a ✋ / 🤖 kategóriájú cikkekre számít.
#   kivételek: vesszővel – ha ilyen szó van a „nem kell” cikkben, az AI nézi meg
#   indok: egy-két mondat, ezt az AI is megkapja

[Űrkutatás]
csoport: Tudomány
leírás: űrhajó, rakéta, űrszonda, műhold, űrhajósok, NASA, ESA, SpaceX
kulcsszavak: űrkutat, űrhaj, űrszond, űrállom, űrrepül, űrtechn, űrmissz, űrsz, űrprogram, űrsét, űrügy, űrutaz, űrturi, űrbe, =űr, =űrben, =űrből, műhold, =nasa, =esa, =iss, spacex, space x, starship, starlink, falcon, marsjár, curiosity, perseverance, artemis, hordozórakét, holdra szállás, holdraszállás, holdmissz, marsra, blue origin, roszkozmosz, asztronauta, kozmonauta, kapu tibor, farkas bertalan

[Csillagászat]
csoport: Tudomány
leírás: bolygók, csillagok, galaxisok, fekete lyuk, üstökös, meteor, a világegyetem
kulcsszavak: csillagász, csillagkép, csillagköd, csillagok, csillagrendsz, =csillag, =csillagot, =csillagra, galaxis, *bolygó, aszteroid, üstökös, fekete lyuk, tejút, univerzum, világegyetem, naprendszer, meteorit, meteorok, meteoroid, =meteor, tűzgömb, jupiter, szaturnusz, uránusz, neptunusz, =plútó, =mars, =marson, =marsi, vénusz, merkúr, holdfogyatkoz, napfogyatkoz, *távcső, *teleszkóp, napkitör, napfolt, napvihar, naptevék, szupernóv, neutroncsill, kvazár, ősrobban, sötét anyag, sötét energ, kozmosz, kozmik, kozmológ, hubble, james webb, =hold, =holdon, =holdat, szuperhold, csillagászat.hu, meteorraj, hullócsill, becsapódási kr

[Fizika]
csoport: Tudomány
leírás: fizika, kvantumfizika, részecskék, gravitáció, kísérletek
kulcsszavak: fizik, asztrofizik, kvantum, részecske, =cern, gravitác, relativit, higgs, neutrín, elektronok, foton, szupravezet, lézer, antianyag, termodinam, nagy hadron, krausz ferenc, attoszekund, termonukleár

[Kémia]
csoport: Tudomány
leírás: kémia, vegyületek, anyagtudomány, új anyagok, nanotechnika
kulcsszavak: kémi, vegyész, vegyület, vegyi, molekul, nanotech, nanorész, nanocs, grafén, anyagtudom, periódusos, katalizátor, polimer, új anyag, fémötvöz, ötvözet

[Matematika]
csoport: Tudomány
leírás: matematika, számelmélet, logikai feladványok, statisztika mint tudomány
kulcsszavak: matemat, algebr, geometri, prímszám, számelmél, erdős pál, valószínűségszám, abel-díj, abel díj, =pi, fraktál, logikai feladv, számtan, egyenlet

[Biológia]
csoport: Tudomány
leírás: élőlények működése, sejtek, gének, evolúció, baktériumok mint élőlények
kulcsszavak: biológ, mikrobiol, biotech, genetik, *genom, =gén, =gének, =génje, =génjei, géntechn, génmódos, génszerk, evolúc, =dns, =rns, crispr, =sejt, =sejtek, =sejtje, őssejt, mikrob, bélflór, örökítőany, örökletes, mutáció, klónoz, élővilág, embrió, fehérj, enzim, természetes szelekc

[Őslénytan]
csoport: Tudomány
leírás: dinoszauruszok, fosszíliák, kihalt élőlények, ősemberek leletei
kulcsszavak: őslény, dinoszaur, dínó, =dinó, =dinók, *szaurusz, fosszíli, paleont, mamut, jégkorszak, ősállat, őshal, ősmadár, ősember, neandervölg, emberelőd, előember, trilobit, kövület, megkövesed, borostyán, tyrannos, =t-rex, denisz, homo erect, homo sapien, millió éves

[Földtudomány]
csoport: Tudomány
leírás: földrajz, geológia, vulkánok, földrengések, óceánok, kőzetek
kulcsszavak: geológ, geofiz, *vulkán, földrengés, tektonik, *óceán, gleccser, antarktisz, déli-sark, északi-sark, sarkvidék, jégtakar, jégsapk, ásvány, kőzet, földkéreg, földköp, =földmag, mágneses pólus, mélytenger, tengerfenék, *barlang, légkör, kontinens, földcsuszam, sivatag, drágakő, gyémánt, permafroszt, földrajz, árapály

[Régészet]
csoport: Tudomány
leírás: ásatások, leletek, sírok, romok, elsüllyedt hajók
kulcsszavak: *régész, archeol, ásatás, *lelet, sírhely, sírkamr, =sír, =sírt, =sírja, sírját, temetkez, múmi, piramis, *kincsek, kincslelet, érmelelet, hajóroncs, ókori sír, őskor, bronzkor, kőkor, vaskor, sumér, pompeji, stonehenge, barlangrajz, feltár, római kori, fáraó

[Történelem]
csoport: Tudomány
leírás: történelmi események, korok, uralkodók, világháborúk, évfordulók
kulcsszavak: *történelm, történelem, *történész, középkor, =ókor, ókori, világhábor, szovjetuni, 1956, 1944, 1945, 1848, honfoglal, király, napkirály, császár, egyiptom, viking, római biro, rómaiak, náci, neonáci, holokausz, hitler, sztálin, hidegháb, kádár, trianon, habsburg, árpád-ház, mátyás király, inkák, maják, azték, rejtélyes középk, lovagok, reneszánsz, boszorkánypör, titanic, száz éve, éve történt, évforduló, ezen a napon, múltkor

[Nyelv]
csoport: Tudomány
leírás: magyar nyelv, helyesírás, nyelvtan, idegen nyelvek, szavak eredete
kulcsszavak: nyelvtan, nyelvész, nyelvtud, nyelvtanul, nyelvjár, helyesír, magyar nyelv, anyanyelv, nyelvek, nyelvvizsg, angol nyelv, szótár, szókincs, közmondás, szólás, káromkod, idegen nyelv, szavak, anyanyelvi

[Pszichológia]
csoport: Tudomány
leírás: lélektan, az agy, viselkedés, érzelmek, stressz, alvás, lelki betegségek
kulcsszavak: pszich, =agy, =agyi, =agya, =agyunk, =agyban, =agyat, agykut, agykér, agyműk, agysej, neurol, idegtud, idegsejt, viselkedés, depressz, stressz, szorong, pánikroh, *alvás, alszunk, alszik, álmatlan, álmod, álmok, memóriánk, emlékezet, személyiség, =lelki, mentális, mentálhig, érzelm, intelligenci hányad, =iq, nárcis, empát, boldogság, függőség, kiégés, magány, autiz, adhd, skizofr, terapeuta, önismer

[Filozófia]
csoport: Tudomány
leírás: tudat, szabad akarat, a létezés értelme, etika, nagy gondolkodók
kulcsszavak: filozóf, tudatosság, =tudat, szabad akarat, létezésünk, lét értelme, élet értelme, etikai, erkölcs, platón, arisztotel, szókrat, nietzsche, sztoik, halál után, halálközeli, szimulációban

[Állatok]
csoport: Természet
leírás: vadon élő és háziállatok, madarak, rovarok, halak, állatkert
kulcsszavak: állat, kutya, kutyá, kutyus, macsk, =cica, cicá, kiscic, madár, madar, =hal, =halak, =halat, halfaj, *cápa, *cápá, bálna, bálná, delfin, medve, jegesmedve, mosómedve, barnamedve, anyamedve, *medvé, *farkas, elefánt, oroszlán, tigris, *rovar, bogár, bogara, =pók, =pókok, pókfaj, majom, majmok, csimpánz, gorill, orángut, kígyó, krokodil, aligátor, gyík, béka, =békák, =békát, =békája, békákat, békákk, =méh, =méhek, méhész, darázs, darazs, szúnyog, hangy, kullancs, lepk, pillang, teknős, =róka, rókák, szarvas, vaddisznó, denevér, polip, =ló, =lovak, =tehén, tehene, disznó, sertés, egér, egerek, patkány, sündisz, =sün, =sünik, =sas, baglyok, bagoly, gólya, gólyá, papag, pingvin, zsiráf, víziló, vízilov, panda, kenguru, koala, tarantul, féreg, férgek, kisállat, gazdi, ragadozó, tücskök, védett faj, új faj, állatkert

[Növények]
csoport: Természet
leírás: növények, virágok, fák, erdők, gombák, kertészkedés
kulcsszavak: *növény, virág, gomba, szarvasgomba, varázsgomba, penészgomba, laskagomba, gombá, varázsgombá, szarvasgombá, =fa, =fák, =fát, famatuz, faültet, faápol, *erdő, *erdei, esőerd, kertész, hazikert, *palánt, metsz, falevél, falevel, levelei, növénylev, muskát, orchide, =rózsa, rózsafa, rózsatő, rózsabok, rózsá, tulipán, paradicsomp, gyökér, gyomnöv, gyomirt, bokor, cserje, mag vetés, veteményes, /hazikert, füvész, botanik, arborétum, =moha, mohák, algák, =alga, komposzt, növényvéd

[Környezet]
csoport: Természet
leírás: klímaváltozás, szennyezés, természetvédelem, hulladék, újrahasznosítás
kulcsszavak: *környezet, klímavált, klímavéd, klímacs, klímakat, klímacél, *klíma, éghajlat, globális felmeleg, felmelegedés, *szennyez, szennyvíz, *műanyag, ökológ, ökosziszt, fenntarthat, újrahasznos, természetvéd, természetkár, nemzeti park, biodiverz, *hulladék, szemétl, =szemét, szemetel, szén-dioxid, károsanyag, üvegházhat, kibocsátás, illegális hulladék, vadvéd, korallzát, erdőirt, ökokat, =zöld, veszélyeztetett, vízhiány, repohár, visszavált

[Időjárás]
csoport: Természet
leírás: előrejelzés, vihar, hőség, eső, hó
kulcsszavak: *időjárás, meteorológ, hőhullám, kánikul, =eső, =esőt, esőz, *vihar, havaz, =hó, =havat, hóesés, hőség, előrejelz, melegrek, hidegrek, hőmérséklet, zivatar, lehűl, fagyok, fagyos, jégeső, széllök, hidegfront, melegfront, napsütés, köd, ködös, hőségriaszt, hungaromet, omsz, idokep, időkép, szárazság, tél jön, hideg jön, =fok, fokos, /idojaras

[Betegségek]
csoport: Egészség
leírás: betegségek, járványok, vírusok, tünetek, rák, koronavírus
kulcsszavak: *beteg, =rák, =rákos, =rákot, =rákban, *rákja, rákellen, rákkut, daganat, *vírus, járvány, fertőz, covid, koronav, cukorb, alzheimer, demenc, parkinson, infarkt, *tünet, stroke, influenz, himlő, kanyar, *gyulladás, allergi, asztm, magas vérny, vérnyomás, koleszter, megfáz, köhög, fájdalom, fejfáj, migrén, osteopor, csontritk, ízület, hantav, ebola, malári, lyme, leukémi, szklerózis, elhízás, cukorbeteg, *baktérium, mérgezés, rosszul lett, =kór

[Gyógyászat]
csoport: Egészség
leírás: orvosok, kórházak, kezelések, gyógyszerek, oltások, egészségügy
kulcsszavak: *orvos, gyógy, *gyógyász, *gyógyszer, *gyógyít, vakcin, =oltás, =oltást, =oltások, védőolt, oltóany, műtét, műtöt, sebész, *kórház, *terápi, egészségügy, diagnoszt, diagnózis, patika, transzplant, szervátül, implantát, protézis, antibioti, szűrővizsg, rendelőint, ápoló, mentősök, mentőszolg, háziorv, fogorvos, fogász, klinik, semmelweis, tbc, elsősegély, inzulin, metformin, viagra, ibuprof, =who, fogtöm

[Életmód]
csoport: Egészség
leírás: egészséges étrend, mozgás, fogyás, szépség, divat
kulcsszavak: *életmód, *táplálkoz, vitamin, =mozgás, *edzés, edzett, fitnes, jóga, fogyó, =fogyás, lefogy, fogyni, =diéta, diétá, diétás, kalóri, egészséges, =egészség, egészségünk, wellness, elhíz, túlsúly, étrend, böjt, divat, szépség, smink, frizur, hajfest, =ruha, ruhák, ruhá, cipő, kozmet, bőrápol, köröm, körmök, parfüm, ránc, fiatalos, öregedés, hosszú élet, dohányz, cigarett, alkohol, másnapos, immunrendsz, bőröd, /eletmod, /divat, /szepseg, /egeszseg, magnézium, fehérjebev, /fashion, /beauty, frizura, hajszín, öregít, trükk az egész

[Mesterséges intelligencia]
csoport: Technológia
leírás: AI, ChatGPT, Claude, Gemini, gépi tanulás, deepfake
kulcsszavak: mesterséges intell, mesterségesintell, =ai, =ai-t, =mi-t, chatgpt, openai, gemini, gépi tanul, neurális háló, chatbot, csetbot, deepfake, copilot, =claude, anthropic, =grok, deepseek, midjourney, nagy nyelvi, =gpt, gpt-, altman, llm, dall-e, openai sora, szuperintell

[Szoftver]
csoport: Technológia
leírás: programok, alkalmazások, Windows, Android- és iOS-frissítések, böngészők
kulcsszavak: *szoftver, windows, *alkalmazás, =app, =appok, =appot, =appja, =appal, =applikáció, applikác, *frissítés, frissít, böngésző, chrome, firefox, =ios, linux, ubuntu, operációs, microsoft, programoz, programok, programnyelv, letölt, office, excel, =word, photoshop, adobe, macos, fejlesztők, nyílt forrás, =kód, forráskód, algoritm, vírusirtó, javascript, python, github, felhőszolg, =outlook, =edge, =teams, widget, emoji, béta, telepít

[Hardver]
csoport: Technológia
leírás: számítógép, laptop, tablet, okosóra, processzor, monitor, tévékészülék, kamera
kulcsszavak: *hardver, *processzor, videokárty, *laptop, *számítógép, =ssd, merevlem, pendrive, =memória, memóriák, memóriát, memóriamod, =ram, =ddr5, =intel, intel core, =amd, ryzen, nvidia, geforce, radeon, =gpu, =cpu, monitor, notebook, macbook, imac, =mac, =pc, pc-k, nyomtató, alaplap, tablet, =ipad, ipadek, ipados, *okosór, apple watch, *kijelző, =chip, =chipek, *chip, =csip, =csipek, =csipet, billentyűz, =egeret, fejhallgat, fülhallg, airpods, hangszóró, raspberry, router, okostév, =tévék, oled, kamera, kamerá, fényképező, fotógép, projektor, usb, hdmi, szerver, szuperszám, okosszem, kütyü, pcie, pci express, /laptop, notebookcheck, hwsw, lenovo, asus

[Mobiltelefon]
csoport: Technológia
leírás: okostelefonok, iPhone, Android-telefonok, mobilszolgáltatók, mobilnet
kulcsszavak: *telefon, iphone, *mobil, android, galaxy, xiaomi, redmi, =poco, huawei, =honor, oneplus, =oppo, =vivo, realme, nokia, motorola, pixel, =5g, =6g, =4g, sim-kárty, esim, kétkártyás, yettel, vodafone, =telekom, roaming, térerő, androgeek, mobilarena, ulefone, hajlítható, =sms

[Internet]
csoport: Technológia
leírás: Facebook, Google, YouTube, TikTok, közösségi média, weboldalak, streaming
kulcsszavak: *internet, facebook, =google, google-, youtube, instagram, twitter, tiktok, *közösségi média, közösségi oldal, közösségi háló, =web, webes, *weboldal, webhely, honlap, gmail, whatsapp, messenger, viber, telegram, snapchat, reddit, wikiped, streaming, netflix, hbo max, disney+, disney plus, youtuber, influenszer, online, =wifi, wi-fi, =wlan, szélessáv, zuckerberg, =meta, =x-en, keresőóri, e-mail, emailek, mémek, =mém, vírusvideó, podcast, tartalomgyárt, amazon, dróton, megapro

[Kiberbiztonság]
csoport: Technológia
leírás: hackerek, vírusok a gépen, átverések, jelszavak, adatvédelem
kulcsszavak: *kiber, hacker, hekker, meghekk, adatvéd, *adatlop, adatszivárg, kiszivárgott adat, adatbizton, jelsz, *zsarolóv, adathal, átver, =csalók, csalókr, csalóktól, kibercsal, =csaló, internetes csal, online csal, adathalász, banki csal, csalás a, titkosít, malware, trójai, kártev, kémprog, kémked, lehallg, biztonsági rés, sebezhető, sérülékeny, kétfaktor, spam, gdpr, megfigyel, kéretlen, botnet, zombihál, ddos

[Videójátékok]
csoport: Technológia
leírás: PC-, konzol- és mobiljátékok
kulcsszavak: *videojáték, *videójáték, játékfejl, playstation, =ps5, =ps4, =ps6, xbox, nintendo, =steam, steam deck, =gamer, gaming, =gta, minecraft, fortnite, *konzol, e-sport, esport, mobiljáték, játékteszt, call of duty, =fps, rpg, gamekapocs, pcguru, /jatek, epic games, ubisoft, blizzard, pokémon, assassin, játékadap, dlc

[Robotok]
csoport: Technológia
leírás: robotok, drónok, automatizálás
kulcsszavak: *robot, =drón, *drón, drónok, androidok, boston dynamics, exoskel, automatizál, humanoid

[Energia]
csoport: Technológia
leírás: áram, gáz, üzemanyag, atomerőmű, napelem, akkumulátor, rezsi
kulcsszavak: *energia, napelem, naperőm, *erőmű, atomerőm, =paks, =pakson, paksi, akkumulát, akkugyár, akku, áramszün, áramár, =áram, =áramot, földgáz, =gáz, =gázt, gázvezet, gázár, kőolaj, olaj, gázolaj, olajár, =olaj, benzin, *üzemanyag, szélerőm, szélturb, =rezsi, rezsics, rezsit, rezsiv, rezsik, rezsije, rezsiszt, rezsitám, fúziós, hidrogén, barátság vezeték, török áramlat, villanyszám, tűzifa, hőszivatty, uránium, reaktor, szénbány, lng, konnektor

[Technológia]
csoport: Technológia
leírás: találmányok, mérnöki újítások, 3D nyomtatás, virtuális valóság – ami a többi műszaki szóba nem fér bele
tartalék: igen
kulcsszavak: *találmány, feltalál, innovác, technológ, szabadal, 3d nyomt, 3d-nyomt, virtuális való, kiterjesztett való, =vr, =ar, mérnök, okosotthon, =gps, navigác, jövő techn, futuriszt, high-tech, csúcstechn, mikroelektr, digitális, digitaliz, blokklánc, prototípus, fejlesztés, szuperkond, elon musk, tech cég, startup, /tech

[Járművek]
csoport: Közlekedés
leírás: autók, motorkerékpárok, kamionok, kerékpárok, villanyautók
kulcsszavak: =autó, =autók, =autót, =autója, =autóját, =autóval, =autóból, =autóban, =autós, =autósok, autóipar, autógyár, autómárk, autópiac, autóteszt, *autók, villanyautó, teherautó, személyautó, használtautó, sportautó, elektromos autó, luxusautó, kisautó, városi autó, motorker, motorbic, =motoros, =motorok, *robogó, motor, villanymotor, dízelmotor, leapmotor, tesla, bmw, =audi, mercedes, toyota, honda, =ford, volkswagen, =vw, skoda, suzuki, hyundai, =kia, porsche, ferrari, lambo, renault, peugeot, dacia, volvo, byd, geely, =hibrid, plug-in, kamion, teheraut, kerékp, *bicikli, bicaj, =bringa, *bringa, roller, elektromosroller, villanyroller, jármű, *járműv, önvezet, totalcar, vezess.hu, /auto, /cegauto, autoszektor, autonavigator, lóerő, kabrió, =suv, elektromos hajtás, szedán, téligumi, nyárigumi, műszaki vizsg, veterán aut, kocsi, kocsik

[Repülés]
csoport: Közlekedés
leírás: repülőgépek, légitársaságok, repülőterek, helikopterek
kulcsszavak: *repülő, *repülés, légi közl, légitárs, légiközl, légikat, utasszáll, boeing, airbus, helikopt, pilót, wizz, ryanair, lufthans, concorde, kényszerlesz, felszáll, járatok, járattöröl, vadászgép, ferihegy, *reptér, *reptere, *repteré, stewardess, légiutas, légijárat, comac, szuperszon, hőlégb, léghaj, wizzair, turbulenc, *repülőtér, közvetlen járat

[Közlekedés]
csoport: Közlekedés
leírás: utak, vasút, busz, BKK, MÁV, hajók, forgalom, jogosítvány
kulcsszavak: *közleked, autópály, =máv, máv-, =vonat, =vonatok, vonatb, vonatt, vonatj, *vasút, vonatra, vonatr, vonaton, vonattal, vonatot, vonatoz, vonatköz, vonatbal, vonatgáz, vonatnak, tehervonat, személyvonat, motorvonat, gyorsvonat, =bkk, =bkv, =busz, busz, kisbusz, autóbusz, volánbusz, pótlóbusz, turistabusz, iskolabusz, távolsági busz, buszok, =metró, metróp, útlezár, útdíj, =dugó, torlód, *villamos, jogosítv, jogsi, forgalom, körforgalom, csúcsforg, vonatforg, közúti forg, forgalmi rend, =hajó, hajók, hajó, teherhajó, óceánjáró, kompbal, =komp, =kompok, komptrag, alagút, híd, hidat, kresz, sebességhat, traffipax, parkol, pályamatric, taxi, uber, vasúti, volánb, volán, zebrán, utasok, intercity, sztrájkol a máv, gyorshajt, útfelúj, menetrend, kátyú

[Politika]
csoport: Emberek
leírás: magyar belpolitika, kormány, pártok, választás, önkormányzatok
kulcsszavak: orbán, magyar péter, fidesz, tisza párt, tisza-korm, tisza korm, tisza-párt, *tiszás, tiszás, parlament, *miniszter, *kormány, országgyűl, választások, választás, választó, ellenzék, államtitk, alkotmány, alaptörv, *önkormányz, polgármest, =dk, jobbik, mi hazánk, momentum, =kdnp, =mszp, gyurcsány, dobrev, karácsony gerg, lázár jános, szijjártó, gulyás gerg, rogán, novák katal, sulyok tam, rétvári, semjén, kubatov, hadházy, toroczkai, vona gáb, képviselő, frakció, kampány, közmédia, propagand, =ner, =ner-es, neres, matolcsy, mészáros lőr, köztársasági, voksol, szavaz, kétharmad, szuverenitásv, /belpol, /politika, belföld politika, politik, /belfold/politika, =tisza, vitézy, forsthoffer, kapitány istván, tarr zoltán, hankó, ruszin-szendi, vagyonvisszaszerz, baka andrás, deutsch tamás, rendszervált, közpénz, integritás hat, puzsér

[Világpolitika]
csoport: Emberek
leírás: külföldi politika, nagyhatalmak, EU, NATO, nemzetközi kapcsolatok
kulcsszavak: trump, putyin, zelenszk, biden, kamala, =eu, =eu-s, =eu-ban, =eu-nak, európai uni, európai biz, európai parl, =uniós, =unió, =nato, nato-, brüssz, külpolit, geopolit, diplom, =ensz, macron, merz, =afd, von der ley, netanj, erdogan, kim dzsong, hszi csin, pekingi vez, fehér ház, pentagon, kreml, szankció, vámháb, =vámok, brexit, migráció, menekült, külügy, amerikai elnök, orosz elnök, ukrán elnök, elnökválaszt, nagykövet, merényl, fico, vučić, vucic, szenátus, kongresszus, /kulpol, külföld politika, orosz-ukrán, =irán, =iráni, =iránt, =iránnal, =iránban, =irántól, =irániak, tajvan, grönland, venezuel, amerikai kül, állampuccs, európai polit, ?orosz, ?oroszorsz, ?kína, ?kínai, ?amerikai, ?németorsz, ?lengyelorsz, ?szlováki, ?románi, ?szerbi, ?horvátorsz, ?franciaorsz, ?japán, ?koreai, ?/nagyvilag, ?/kulfold, ?moszkva, ?ukrajna, ?egyesült államok, ?románia

[Háború]
csoport: Emberek
leírás: háborúk, hadsereg, fegyverek, katonák, terrorizmus
kulcsszavak: =háború, *háború, hadsereg, haderő, *katona, *katoná, fegyver, *fegyveres, atomfegyv, lézerfegyv, lőfegyv, =tank, tankok, harckocs, rakéta, atomrak, rakétá, bomba, atombomb, hidrogénbomb, robbanószer, bombá, *bombáz, bombáz, =front, frontvon, frontján, honvéd, =gáza, gázai, vadászgép, terror, hamász, hezboll, izrael, ukrajna, ukrajná, ukrán, atomfegy, hadihaj, tengeralattj, hadiipar, hadművel, tűzszün, békemeg, béketárgy, béketerv, légvéd, légicsap, dróntámad, offenzív, sorkaton, toborz, front több, elesett, orosz csap, invázi, külföld konfliktus, kassai légi, hirosim

[Gazdaság]
csoport: Emberek
leírás: cégek, ipar, piac, tőzsde, infláció, ingatlanpiac
kulcsszavak: *gazdaság, *gazdasági, infláci, befektet, *tőzsde, *tőzsdé, részvény, =gdp, =cég, =cégek, =cége, =céget, =cégnek, *vállalat, *vállalk, =piac, =piacon, =piacot, *piac, piaci, árfolyam, euró árf, forint árf, =forint, forintár, *üzlet, milliárd, =ipar, *ipar, gyárt, =gyár, gyárat, export, import, jegybank, =mnb, költségvet, deficit, államadós, ingatlanpiac, ingatlanár, kereskedel, bitcoin, kriptov, csődb, csődö, felszámol, tulajdonos, =ksh, beruház, konjunkt, recesszi, vezérigazg, uniós forrás, uniós pénz, privatbankar, portfolio, vilaggazdasag, mfor, novekedes.hu, /gazdasag, /uzlet, gazdaság pénzügy, aranyár, hitelminős, multik, =multik, =multi, multinac

[Pénzügyek]
csoport: Emberek
leírás: fizetés, nyugdíj, adó, hitel, bank, árak, spórolás, munkahely
kulcsszavak: *nyugdíj, fizetés, kifizetés, kezdőfizet, átlagfizet, fizetések, =bér, =bérek, =béren kív, bérek, órabér, bérszámf, átlagbér, bérem, bruttó, nettó, minimálb, béremel, =adó, =adót, =adók, vagyonadó, adómentes, adócsökk, adóemel, adóhat, adózás, adóval, adórend, iparűzési adó, adókedv, adóz, adóbev, szja, áfa, =nav, *hitel, =bank, =bankok, bank, jegybank, nagybank, világbank, privátbank, bankkár, =ár, =árak, =ára, *anyagárak, energiaárak, lakásárak, olajárak, élelmiszerárak, jegyárak, áremel, árstop, árrés, drágul, olcsóbb, drágább, megdrág, =akció, =akciós, =akciót, =akciók, akcióban, leértékel, spórol, megtakar, munkahely, munkaváll, munkanélk, munkaerő, munkaügy, álláshir, =állás, családi pótl, családi adó, állami támogatás, családtámog, lakástámog, támogatást kap, segély, otthon start, =csok, babaváró, állampapír, =pénz, =pénzt, *pénz, készpénz, revolut, =szép, szép-kárty, számlád, villanyszámla, lottó, bevallás, végkielég, home office, penzcentrum, haszonmagazin, alapjövedel

[Jog]
csoport: Emberek
leírás: törvények, bíróság, perek, szabályok, ügyintézés, okmányok
kulcsszavak: jog, alapjog, büntetőjog, közjog, nőjog, szerzői jog, sztrájkjog, *jogász, *jogszab, *törvény, bíróság, bírói, =per, =pert, =perel, beperel, perelhet, *szabályoz, szabály, új szabály, büntetőj, ügyintéz, *bírság, büntetés, rendelet, =kúria, személyi ig, okmány, ügyfélkapu, ügyfélkapu+, ügyvéd, ítélet, ítélt, elítél, ügyészség, közjegyz, örökl, örökség, végrendel, fellebbez, strasbourg, tilos, betilt, tiltás, engedély, szerződés, belföld jog, kötelező, magyar közlöny, állampolgárs, dápp

[Bűnügy]
csoport: Emberek
leírás: bűncselekmények, gyilkosság, lopás, csalás, nyomozás, börtön
kulcsszavak: *bűnügy, *gyilk, *gyilok, rendőr, =lopás, lopott, ellop, meglop, lopj, *rabló, *rablás, kirabol, elrabol, bűnöz, bűncsel, *bűnös, letartózt, őrizet, *börtön, *kábítószer, drog, kokain, heroin, erőszak, *bántalmaz, *nyomoz, ügyész, megölt, megöl, agyonl, lelőtt, lelőt, *lövöldöz, *lövés, késel, megkésel, leszúr, szúrta, gyanúsít, vád alá, vádat, vádlott, vádolj, emberrabl, emberölés, *maffia, *maffiá, körözött, körözik, zaklat, megtámad, elfogt, *holttest, eltűnt, eltünt, eltűnésé, sikkaszt, korrupc, tolvaj, pedofil, sorozatgy, garázda, verekedés, rongál, csempész, kihallgat, /kek-hirek, /kekhirek, kék hírek, túszejt, fojtott, megfojt, vesztegetés, költségvetési csal

[Baleset]
csoport: Emberek
leírás: közlekedési és más balesetek, tűz, robbanás, tragédiák
kulcsszavak: *baleset, ütközött, ütközés, összeütköz, karambol, elütött, elgázol, *gázolás, gázolt, lezuhan, zuhant, lezuhant, kizuhant, bezuhant, zuhanás, tűzolt, =tűz, =tüzet, kigyullad, lángol, lángok, tűzeset, leégett, robbanás, gázrobban, felrobban, vízbe ful, megfullad, fulladt, *tragédia, *tragédiá, *tragik, *halálos, meghalt, halálra, életét veszt, *áldozat, kisikl, elsodor, összedől, leszakadt, összeoml, áramütés, sérült, megsérült, katasztrófavéd, mentők

[Katasztrófák]
csoport: Emberek
leírás: árvíz, erdőtűz, földrengés, hurrikán, aszály, pusztító viharok
kulcsszavak: *katasztrófa, *katasztrófá, *árvíz, *árvizek, áradás, áradások, *cunami, hurrikán, tornádó, *erdőtűz, *erdőtüz, bozóttűz, *aszály, lavina, lavinák, földcsusz, földrengés, vulkánkit, *tájfun, ciklon, szökőár, evakuál, éhínség, kitelepít, belvíz, pusztító, világvége, sáskaj

[Oktatás]
csoport: Emberek
leírás: iskola, egyetem, tanárok, diákok, érettségi
kulcsszavak: *oktatás, *iskola, *iskolá, egyetem, tudományegyet, műegyetem, érettségi, *tanár, diák, kisdiák, cserediák, középiskol, *óvoda, *óvodá, óvod, bölcsőd, felvételi, pedagóg, gimnázi, tanév, tankönyv, tanulók, hallgatók, =elte, tanít, kréta, diplomá, ösztöndíj, szakképz, pisa-felm, pisa felm, kollégium, belföld oktat, ponthatár

[Mezőgazdaság]
csoport: Emberek
leírás: gazdálkodás, termények, állattartás, agrártámogatás
kulcsszavak: mezőgazd, *agrár, gazdák, gazdálk, *termelő, *termesz, =termés, terméseredm, állattart, állattenyész, szántó, traktor, =búza, búzá, =kukorica, kukoricá, repce, napraforgó, szőlész, borász, gyümölcsterm, öntözés, öntöző, *műtrágya, kombájn, =aratás, aratás, vetés, agroinform, agrarszektor, falugazd, takarmány, ültetv, baromfi, juhász, sertéstart, szántóföld, termőföld, madárinflu, száj- és köröm, /szantofold, gazdaság mezőgazd

[Társadalom]
csoport: Emberek
leírás: népesség, közélet, tüntetés, szegénység, esélyegyenlőség, szokások
tartalék: igen
kulcsszavak: *társadalm, társadalom, népesség, népszáml, lakosság, *szegény, hajléktal, demográf, születésszám, diszkrimin, rasszi, *közélet, közvélemény, felmérés, tüntet, diáktüntet, tüntetés, sztrájk, =nők, női egyen, feminis, önkéntes, adomány, jótékony, lmbtq, meleg pár, =pride, romák, =roma, idősek, nyugdíjasok, generáci, fiatalok, =falu, faluban, település, kisebbség, bevándorl, emberi jog, belföld közélet, városlak, /kozelet, magyarok, civil szerv, =civilek

[Film]
csoport: Kultúra
leírás: filmek, sorozatok, tévéműsorok, színészek mint alkotók
kulcsszavak: =film, *film, *sorozat, =mozi, *mozi, színész, hollywood, =oscar, oscar-díj, emmy, golden globe, *tévéműsor, =tévé, tévés, =tv, =tv2, =rtl, tv-műsor, megasztár, *műsorvez, filmrendez, *forgatás, exatlon, sztárban szt, dancing with, házasság első, farm vip, nagy ő, valóságshow, *vetélked, evad, évad, epizód, *trailer, előzetes, marvel, star wars, harry potter, trónok har, agymenők, port.hu, /teve, /kepernyo, /tv-, *dokumentumf, animác, disney, premier, bemutatóját, james bond, barátok közt, híradó, /filmklub, /streaming, /film, sci-fi, streamingaj

[Zene]
csoport: Kultúra
leírás: zenészek, koncertek, dalok, fesztiválok
kulcsszavak: =zene, zene, könnyűzene, komolyzene, filmzene, népzene, zenei, zenész, *koncert, énekes, énekel, =dal, =dala, =dalok, dalszöv, =album, albuma, =lemez, *zenekar, *fesztivál, sziget feszt, spotify, *rapper, =rap, eurovízi, operah, =opera, metallica, beatles, taylor swift, azahriah, =dj, gitár, zongor, karmest, turnéz, turné, slágerl, sláger, grammy, sztárok a szig, megadeth, ac/dc, rolling stones, énekli, /zene

[Művészet]
csoport: Kultúra
leírás: könyvek, színház, festészet, múzeum, kiállítás, hagyomány
kulcsszavak: *művész, *művészet, kulturál, =kultúra, *könyv, könyvek, *színház, színpad, *festmény, *festő, festett, *múzeum, kiállít, irodalm, =író, =írók, =írója, regény, =vers, =versek, =költő, költő, szobor, szobr, balett, táncos, néphagy, népművés, hagyomány, =húsvét, =farsang, fotópályáz, fotós, fotóművész, galéri, képregény, kézirat, krasznahorkai, petőfi, ady endre, műkincs, műalkot, kultúra színház, /kultur, díszlet, versmond, nobel-díjas író, népszokás

[Vallás]
csoport: Kultúra
leírás: egyházak, pápa, Biblia, vallási ünnepek
kulcsszavak: vallás, hitvallás, =pápa, =pápát, =pápának, pápai, egyház, egyházm, *templom, isten, *biblia, *bibliai, keresztény, keresztyén, katolik, vatikán, iszlám, muszlim, zsidó, buddh, hindu, püspök, bíboros, =pap, papok, =jézus, *jézus, imádk, imáds, =mise, szerzetes, kolostor, zarándok, =apát, apátság, =apáti, szentszék, =szent, lelkész, reformátu, mecset, zsinagóg, xiv. leó, ferenc pápa, ördögűz, dalai láma

[Sport]
csoport: Kultúra
leírás: minden sportág, versenyek, sportolók
kulcsszavak: sport, autósport, motorsport, népsport, élsport, labdajáték, *futball, labdarúg, =foci, foci, focis, =forma-1, forma 1, forma1, =f1, *kézilabda, *kézilabdá, *kosárlabd, vízilabd, jégkorong, *olimpi, paralimpi, =vb, =vb-n, =eb, =eb-n, vb-döntő, világbajnok, európa-bajn, *bajnok, bajnokság, =meccs, *meccs, *mérkőzés, =fradi, ferencváros, ftc, újpest fc, honvéd fc, dvsc, videoton, real madrid, barcelona, =barca, =barcelona, liverpool, arsenal, bayern, manchester, chelsea, juventus, psg, messi, ronaldo, mbapp, szoboszlai, marco rossi, *válogatott, bajnokok ligája, =bl, =bl-, uefa, fifa, =nb, nb i, =gól, =gólt, =gólja, gólok, edző, =edzője, =kapus, csatár, játékvez, tenisz, wimbledon, djokovic, roland garros, =úszó, úszóbaj, úszók, úszás, hosszú katin, milák, birkóz, ökölv, boksz, =ufc, vívó, kajak, kenu, evezős, atlét, maraton, triatlon, gyorskorcs, =síelő, tour de fr, ralikr, dakar, motogp, verstappen, hamilton, leclerc, norris, hungaroring, nagydíj, sakk, sakkoz, dobogó, =érmes, ezüstérm, bronzérm, aranyérm, nemzetisport, m4sport, /sport, /foci, kispad, kick-off, igazolás a, tabell

[Sztárok]
csoport: Kultúra
leírás: hírességek magánélete, királyi család, bulvár
kulcsszavak: sztár, világsztár, filmsztár, popsztár, tévésztár, *sztárok, =celeb, *celeb, bulvár, herceg, hercegn, katalin hercegn, *harry herceg, meghan, károly király, kardashian, való világ, valóvilág, szakítottak, szakított, szakítás, válása, elválik, eljegyz, esküvő, összeházas, terhes, *babát vár, =modell, playmate, szépségkirályn, dögös, *bikini, szexi, megmutatta, kitálalt, luxusél, story.hu, velvet, /sztar, /celeb, /hazai_sztar, /magyar-sztar, sztárvilág, híresség, tóth gabi, győzike, kylie, angelina jolie, brad pitt, beckham, =exe, =exét, =exével, volt férj, volt feleség, /sztarvilag, rubint réka

[Utazás]
csoport: Mindennapok
leírás: nyaralás, látnivalók, szállodák, kirándulás, Balaton
kulcsszavak: =utazás, utazás, utazási, utazó, utazz, turist, űrturist, *turizmus, *nyaral, =nyaralás, *szálloda, *szállodá, szállás, =hotel, *balaton, kirándul, *strand, tengerpart, látnival, túraút, túráz, kemping, airbnb, *üdülő, útlevél, adria, horvát teng, városnéz, *világörökség, idegenforg, útikönyv, kilátó, =utazna, =utaznál, *vakáci, =fürdő, =fürdők, fürdőben, gyógyfürd, termálfürd, =sziget, szigetek, szigetén, élménypark, /utazas, úti cél, tokaj, velencei-tó, mátra, bükk, őrség, karácsonyi vásár

[Ételek]
csoport: Mindennapok
leírás: receptek, éttermek, italok, élelmiszerek
kulcsszavak: *recept, *gasztro, *étterem, *étterm, =süti, sütit, sütik, aprósüt, sütemény, sütés, süssü, =étel, étel, ételek, készétel, főétel, =főzés, főzz, főzni, főzöl, *konyha, konyhá, =bor, =borok, =bort, =sör, =sört, sörök, =kávé, kávét, *kávé, kávéz, élelmisz, *gyümölcs, *zöldség, csokol, csoki, =hús, =húst, húsok, *húsos, csirk, =torta, tortá, kenyér, =sajt, sajtot, sajtos, =sajtok, sajtt, tészta, tésztá, =leves, =levest, =levesek, levesbe, =levese, húsleves, pörkölt, gulyásl, =gulyást, babgul, lángos, pizza, hambur, mcdonald, =kfc, vacsora, reggeli recept, ebéd, tojás, méz, fűszer, saláta, salátá, pálinka, whisky, koktél, bejgli, mézeskal, szakács, séf, michelin, cukrász, görögdinny, dinnye, eper, =alma, almáspit, =almát, =almából, burgony, krumpli, hagyma, fokhagy, mindmegette, nosalty, sobors, /recept, tejföl, =tej, =rizs, életmód gasztron, kifli, pékség, finomság, /gasztro, omlós, fagyaszt

[Otthon]
csoport: Mindennapok
leírás: háztartás, takarítás, lakberendezés, felújítás, praktikák
kulcsszavak: =otthon, otthoni prakt, otthonod, lakberend, =lakás, lakásfel, lakásdek, háztart, takarít, nagytakar, felújít, *bútor, *szoba, *szobá, nappaliban, fürdőszob, mosás, mosógép, mosogat, *penész, folttiszt, szőnyeg, hűtőszekr, =hűtő, háztáji, barkács, csináld mag, dekoráci, karácsonyfa, adventi kosz, praktik, fűtés, légkondi, kandalló, klímaberend, szúnyogháló, vízkő, porszív, dugulás, ablakmos, /otthon, életmód otthon, ágynem, tisztíts, ecettel, szódabikarb

[Épületek]
csoport: Mindennapok
leírás: házak, építkezés, építészet, felhőkarcolók, várak, hidak, mobilház
kulcsszavak: *épület, építés, lakásépít, újjáépít, útépít, építész, építkez, *építmény, felhőkarc, =ház, =házak, =házat, =háza, házépít, családi ház, passzívház, könnyűszerk, mobilház, mobilotthon, faház, *toronyház, *torony, =vár, =várak, =vára, várrom, kastély, palota, palotá, lakópark, lakótelep, panelház, panellak, =panel, társasház, tetőtér, tégla, tégl, beton, műemlék, kúria épül, stadion, *stadion, romos, bontás, lebont, átadták a, =híd, =hidat, hídfel, építőanyag, építőipar, ingatlan, ingatlan eladó, vázszerk, stadionép

[Család]
csoport: Mindennapok
leírás: gyerekek, szülők, párkapcsolat, szerelem, szexualitás
kulcsszavak: =család, =családi, családja, családj, *párkapcs, *szerelm, szerelem, szerelm, =szex, *szexu, szexi élet, =pornó, *pornó, *házasság, házaspár, *gyermek, *gyerek, =gyerek, kisfiú, kislány, *kisbab, =baba, =babák, babanév, újszülött, csecsem, ikerpár, ikertest, ikreket, ikrekkel, szülés, terhesség, kismam, =szülő, =szülők, =szülei, anyuk, =anya, =apa, =apuka, édesany, édesap, nagymam, nagypap, nagyszül, unoka, =válás, randi, megcsal, hűtlen, tinder, társker, =férfiak, kamasz, tinédzs, örökbefog, barátság, anyós, névnap, utónév

[Rejtélyek]
csoport: Mindennapok
leírás: ufók, horoszkóp, jóslatok, megmagyarázhatatlan esetek, összeesküvés-elméletek
kulcsszavak: horoszk, csillagjegy, =ufó, =ufók, ufóé, ufót, ufóf, =ufo, ufo-, idegen civil, idegen lény, =idegenek, *földönkív, jóslat, jóslá, jósnő, *rejtély, rejtély, paranorm, parajel, *kísértet, =szellem, szellemek, szellemjár, tarot, asztrol, összeeskü, numerol, megmagyarázhat, bigfoot, jeti, loch ness, atlantisz, bermuda, babona, balszerencs, péntek 13, nostradam, =baba vanga, vanga, ezoter, mágia, boszorkány, napi üzenet, sorsszám, 51-es kör, telepát, vámpír, vízönt, skorpiók, skorpiónak, bikák, ikreknek, nyilasok, =kosok, mérlegek, csillagjegyek

[Érdekességek]
csoport: Mindennapok
leírás: furcsa, vicces, különleges dolgok, rekordok, kvízek – ha más nem illik rá
tartalék: igen
kulcsszavak: furcsa, *bizarr, különleges, =rekord, *rekord, érdekes, hihetetlen, vicces, elképeszt, *kvíz, kvíz, teszteld, tudtad, tudta, megdöbbent, döbbenet, szokatlan, guinness, legnagyobb, legkisebb, legdrágább, *videóval, =videó, szenzáci, =képek, fotókon, meglepő, titka, titok, poén, tréfa, április elsej, igaz történet, különös, ritka, /erdekes, /mindekozben, rejtvény, keresztrejtv, ördöglakat, puzzle, sudoku, logikai játék, őrült, hátborzong, titokzatos

[Tárgyak]
csoport: Mindennapok
leírás: megvehető, megfogható dolgok, termékek, boltok, vásárlás (sátor, ruhadarab, szerszám, ajándék)
kulcsszavak: pin by, pinterest, banggood, geekbuying, aliexpress, rendeljkinait, =ajándék, *ajándék, arukereso, mediamarkt, *szerszám, =sátor, =kés, =kések, konyhakés, vadászkés, bicska, zseblámpa, =táska, táskák, hátizsák, pulóver, kabát, =óra, karóra, *webshop, webáruh, =temu, shein, *vásárl, vásárol, bevásárol, megvásárol, black friday, fekete péntek, =aldi, =lidl, tesco, =spar, =auchan, ikea, =kft, gladius.hu, joom.com, webáruház, legjobb ár, /termek, /shop, /vasarlas, akku nélkül, =db, =mm, =cm, =fúró, fúrógép, csavar, ponyva, játékbolt, =lego, =legó, legót, használt, elektromos borot, startlap.hu/vasarlas, acebeam, flashlight
`;
