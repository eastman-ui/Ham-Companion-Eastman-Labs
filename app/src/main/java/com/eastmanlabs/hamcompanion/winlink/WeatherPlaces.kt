package com.eastmanlabs.hamcompanion.winlink

/** A US weather radar. */
class RadarSite(val id: String, val lat: Double, val lon: Double, val name: String)

/** A radar picture Winlink's catalog has. The catalog gives only a region: [site] was seen in its replies or is the radar there that fits best. */
class RadarPicture(val id: String, val site: RadarSite, val region: String)

/** Every US National Weather Service radar, from its public list (api.weather.gov, 2027-01-01). Its pictures are centered on it. */
val RADAR_SITES: Map<String, RadarSite> by lazy { SITES.split(';').map { it.split(',') }.associate { (id, lat, lon, name) -> id to RadarSite(id, lat.toDouble(), lon.toDouble(), name) } }

/** The catalog's radar pictures of one radar each. Left out: pictures of a whole part of the country, and second names for the same picture. */
val RADAR_PICTURES: List<RadarPicture> by lazy { PICTURES.split('|').map { it.split(' ', limit = 3) }.map { (id, site, region) -> RadarPicture("US.RAD.$id", RADAR_SITES.getValue(site), region) } }

private const val SITES = "KABR,45.456,-98.413,Aberdeen;KABX,35.150,-106.824,Albuquerque;KAKQ,36.984,-77.007,Norfolk;KAMA,35.233,-101.709,Amarillo;KAMX,25.611,-80.413,Miami;" +
    "KAPX,44.906,-84.720,Northern Michigan;KARX,43.823,-91.191,La Crosse;KATX,48.195,-122.496,Seattle;KBBX,39.496,-121.632,Beale AFB;" +
    "KBGM,42.200,-75.985,Binghamton;KBHX,40.498,-124.292,Eureka (Bunker Hill);KBIS,46.771,-100.760,Bismarck;KBLX,45.854,-108.607,Billings;" +
    "KBMX,33.172,-86.770,Birmingham;KBOX,41.956,-71.137,Boston;KBRO,25.916,-97.419,Brownsville;KBUF,42.949,-78.737,Buffalo;KBYX,24.597,-81.703,Key West;" +
    "KCAE,33.949,-81.119,Columbia;KCBW,46.039,-67.806,Caribou;KCBX,43.490,-116.236,Boise;KCCX,40.923,-78.004,State College;KCLE,41.413,-81.860,Cleveland;" +
    "KCLX,32.656,-81.042,Charleston SC;KCRP,27.784,-97.511,Corpus Christi;KCXX,44.511,-73.166,Burlington;KCYS,41.152,-104.806,Cheyenne;" +
    "KDAX,38.501,-121.678,Sacramento;KDDC,37.761,-99.969,Dodge City;KDFX,29.273,-100.280,Laughlin AFB;KDGX,32.280,-89.984,Jackson/Brandon MS;" +
    "KDIX,39.947,-74.411,Philadelphia;KDLH,46.837,-92.210,Duluth;KDMX,41.731,-93.723,Des Moines;KDOX,38.826,-75.440,Dover AFB;KDTX,42.700,-83.472,Detroit;" +
    "KDVN,41.612,-90.581,Quad Cities;KDYX,32.538,-99.254,Dyess AFB;KEAX,38.810,-94.264,Pleasant Hill;KEMX,31.894,-110.630,Tucson;KENX,42.587,-74.064,Albany;" +
    "KEOX,31.461,-85.459,Ft Rucker;KEPZ,31.873,-106.698,El Paso;KESX,35.701,-114.891,Las Vegas;KEVX,30.565,-85.922,Eglin Afb;" +
    "KEWX,29.704,-98.029,Austin/San Antonio;KEYX,35.098,-117.561,Edwards AFB;KFCX,37.024,-80.274,Roanoke;KFDR,34.362,-98.977,Altus AFB;" +
    "KFDX,34.634,-103.619,Cannon AFB;KFFC,33.363,-84.566,Atlanta;KFSD,43.588,-96.729,Sioux Falls;KFSX,34.574,-111.198,Flagstaff;KFTG,39.787,-104.546,Denver;" +
    "KFWS,32.573,-97.303,Dallas/Ft Worth;KGGW,48.206,-106.625,Glasgow;KGJX,39.062,-108.214,Grand Junction;KGLD,39.367,-101.700,Goodland;" +
    "KGRB,44.499,-88.111,Green Bay;KGRK,30.722,-97.383,Ft Hood;KGRR,42.894,-85.545,Grand Rapids;KGSP,34.883,-82.220,Greer;KGWX,33.897,-88.329,Columbus AFB;" +
    "KGYX,43.891,-70.256,Portland ME;KHDC,30.520,-90.407,Hammond;KHDX,33.077,-106.120,Holloman AFB;KHGX,29.472,-95.079,Houston;" +
    "KHNX,36.314,-119.632,San Joaquin Valley;KHPX,36.737,-87.285,Ft Campbell;KHTX,34.931,-86.084,Northeast Alabama;KICT,37.654,-97.443,Wichita;" +
    "KICX,37.591,-112.862,Cedar City;KILN,39.420,-83.822,Cincinnati;KILX,40.150,-89.337,Lincoln;KIND,39.707,-86.280,Indianapolis;KINX,36.175,-95.564,Tulsa;" +
    "KIWA,33.289,-111.670,Phoenix;KIWX,41.359,-85.700,Northern Indiana;KJAX,30.485,-81.702,Jacksonville;KJGX,32.675,-83.351,Robins AFB;" +
    "KJKL,37.591,-83.313,Jackson KY;KLBB,33.654,-101.814,Lubbock;KLCH,30.125,-93.216,Lake Charles;KLGX,47.117,-124.107,Langley Hill;" +
    "KLNX,41.958,-100.576,North Platte;KLOT,41.604,-88.084,Chicago;KLRX,40.740,-116.803,Elko;KLSX,38.699,-90.683,St Louis;KLTX,33.989,-78.429,Wilmington;" +
    "KLVX,37.975,-85.944,Louisville;KLWX,38.976,-77.487,Sterling;KLZK,34.836,-92.262,Little Rock;KMAF,31.943,-102.189,Midland/Odessa;" +
    "KMAX,42.081,-122.717,Medford;KMBX,48.392,-100.864,Minot AFB;KMHX,34.776,-76.876,Morehead City;KMKX,42.968,-88.551,Milwaukee;" +
    "KMLB,28.113,-80.654,Melbourne;KMOB,30.679,-88.240,Mobile;KMPX,44.849,-93.566,Minneapolis;KMQT,46.531,-87.548,Marquette;KMRX,36.168,-83.402,Knoxville;" +
    "KMSX,47.041,-113.986,Missoula;KMTX,41.263,-112.448,Salt Lake City;KMUX,37.155,-121.898,San Francisco;KMVX,47.528,-97.325,Fargo/Grand Forks;" +
    "KMXX,32.537,-85.790,Maxwell AFB;KNKX,32.919,-117.042,San Diego;KNQA,35.345,-89.873,Memphis;KOAX,41.320,-96.367,Omaha;KOHX,36.247,-86.562,Nashville;" +
    "KOKX,40.866,-72.864,Brookhaven;KOTX,47.681,-117.626,Spokane;KPAH,37.068,-88.772,Paducah;KPBZ,40.532,-80.218,Pittsburgh;KPDT,45.691,-118.853,Pendleton;" +
    "KPOE,31.155,-92.976,Ft Polk;KPUX,38.459,-104.181,Pueblo;KRAX,35.665,-78.490,Raleigh/Durham;KRGX,39.754,-119.462,Reno;" +
    "KRIW,43.066,-108.477,Riverton/Lander;KRLX,38.311,-81.723,Charleston WV;KRTX,45.715,-122.965,Portland OR;KSFX,43.106,-112.686,Pocatello;" +
    "KSGF,37.235,-93.400,Springfield;KSHV,32.451,-93.841,Shreveport;KSJT,31.371,-100.492,San Angelo;KSOX,33.818,-117.636,Santa Ana Mts;" +
    "KSRX,35.290,-94.362,Western Arkansas;KTBW,27.705,-82.402,Tampa;KTFX,47.460,-111.385,Great Falls;KTLH,30.397,-84.329,Tallahassee;" +
    "KTLX,35.333,-97.278,Norman;KTWX,38.997,-96.232,Topeka;KTYX,43.756,-75.680,Ft Drum;KUDX,44.125,-102.830,Rapid City;KUEX,40.321,-98.442,Grand Island;" +
    "KVAX,30.890,-83.002,Moody AFB;KVBX,34.839,-120.398,Vandenberg AFB;KVNX,36.741,-98.127,Vance AFB;KVTX,34.412,-119.179,Los Angeles;" +
    "KVWX,38.260,-87.725,Evansville IN;KYUX,32.495,-114.657,Yuma;PABC,60.792,-161.876,Bethel;PACG,56.853,-135.529,Sitka;PAEC,64.511,-165.295,Nome;" +
    "PAHG,60.726,-151.351,Kenai;PAIH,59.462,-146.301,Middleton Island;PAKC,58.679,-156.629,King Salmon;PAPD,65.035,-147.501,Fairbanks Faa;" +
    "PGUA,13.456,144.811,Andersen AFB;PHKI,21.894,-159.552,South Kauai;PHKM,20.125,-155.778,Kamuela/Kohala Apt;PHMO,21.133,-157.180,Molokai;" +
    "PHWA,19.095,-155.569,South Shore;TJUA,18.116,-66.078,San Juan"

private const val PICTURES = "AR KLZK Arkansas|AZ KIWA Arizona|CCA KDAX Northern California, Sacramento|CCO KFTG Central Colorado|CEFL KMLB Central Florida|" +
    "CEOK KTLX Central Oklahoma|CGI KPAH Cape Girardeau area|CME KCBW Coastal Maine|CMT KBLX Central Montana|CND KBIS Central North Dakota|" +
    "CNE KLNX Central Nebraska|CNESC KLTX Coast of the Carolinas|CNM KABX Central New Mexico|CNNY KTYX Northern New York, central|" +
    "COCAC KVBX Central California coast|COCAS KVTX Southern California coast|CSC KCLX Coastal South Carolina|CTN KOHX Central Tennessee|" +
    "CTX KGRK Central Texas|CWI KMKX Southern Wisconsin|ECA KMXX Eastern Alabama, western Georgia|ECMS KLSX Eastern Missouri, southern Illinois|" +
    "ECNE KUEX East central Nebraska|ECNM KFDX Eastern New Mexico|EFLPH KTLH Florida panhandle, east|EIA KDVN Eastern Iowa, western Illinois|" +
    "EKS KTWX Eastern Kansas|EKSWM KEAX Eastern Kansas, western Missouri|EMI KDTX Eastern Michigan|ENC KMHX Eastern North Carolina|" +
    "END KMVX Eastern North Dakota|ENE KOAX Eastern Nebraska, western Iowa|ENY KENX Eastern New York|ETN KMRX Eastern Tennessee|EVA KAKQ Eastern Virginia|" +
    "EWA KOTX Eastern Washington|EWI KGRB Eastern Wisconsin|FLKW KBYX Key West and southern Florida|GA KJGX Georgia|IA KDMX Iowa|IL KILX Illinois|" +
    "IN KIND Indiana|KY KLVX Kentucky|LINY KOKX Long Island and Connecticut|MARI KBOX Massachusetts and Rhode Island|MD KDOX Maryland and Delaware|" +
    "MIUP KMQT Upper Michigan|NAL KBMX Northern Alabama|NALTN KHTX Northern Alabama, southern Tennessee|NCA KBHX Northern California coast|" +
    "NCCA KBBX North central California|NCMI KDLH Northern Minnesota|NCMT KTFX North central Montana|NCNV KLRX Northern Nevada|" +
    "NCTX KFWS North central Texas|NEFL KJAX Northeast Florida|NEIA KARX Northeast Iowa, southwest Wisconsin|NEIL KLOT Northeast Illinois|" +
    "NEMT KGGW Northeast Montana|NEOH KCLE Northeast Ohio|NEOK KINX Northeast Oklahoma|NEOR KPDT Northeast Oregon|NESD KABR Northeast South Dakota|" +
    "NFL KVAX Northern Florida, southern Georgia|NGA KFFC Northern Georgia|NIN KIWX Northern Indiana|NJ KDIX New Jersey|" +
    "NKS KGLD Northwest Kansas, eastern Colorado|NNC KRAX North Carolina|NNY KCXX Northern New York and Vermont|NTX KFDR Northern Texas, southwest Oklahoma|" +
    "NUT KMTX Northern Utah|NVA KLWX Northern Virginia and Maryland|NWAL KGWX Northwest Alabama, northeast Mississippi|NWAR KSRX Northwest Arkansas|" +
    "NWFL KEOX Northwest Florida, southeast Alabama|NWI KMPX Eastern Minnesota, northern Wisconsin|NWLA KSHV Northwest Louisiana, eastern Texas|" +
    "NWMI KAPX Northwest Michigan|NWNY KBUF Western New York|NWOR KRTX Northwest Oregon|NWPA KPBZ Western Pennsylvania|NWSC KGSP Northwest South Carolina|" +
    "NWWA KLGX Western Washington|OKPH KAMA Oklahoma and Texas panhandles|PSND KATX Puget Sound|SAL KMOB Southern Alabama|SAZ KEMX Southern Arizona|" +
    "SCA KEYX Southern California desert|SCCA KHNX San Joaquin Valley|SCKS KICT South central Kansas|SCTX KEWX South central Texas|" +
    "SECO KPUX Southeast Colorado|SECTX KHGX Southeast Texas coast|SEID KSFX Southeast Idaho|SELA KHDC Southeast Louisiana|SENM KHDX Southern New Mexico|" +
    "SESD KFSD Southeast South Dakota|SFL KAMX Southern Florida|SMS KDGX Mississippi|SNV KESX Southern Nevada|SWAZ KYUX Southwest Arizona|" +
    "SWCA KSOX Southwest California|SWID KCBX Southwest Idaho|SWME KGYX Southwest Maine and New Hampshire|SWNM KEPZ Southwest New Mexico|" +
    "SWOR KMAX Southwest Oregon|SWTX KDFX Southwest Texas|SWUT KICX Southwest Utah|TXCO KLCH Texas and Louisiana coast|TXPH KLBB Texas panhandle, south|" +
    "TXPI KBRO South Texas and Padre Island|WCNV KRGX Western Nevada|WCO KGJX Western Colorado|WCTX KSJT West central Texas|WLA KPOE Western Louisiana|" +
    "WMI KGRR Western Michigan|WMO KSGF Southwest Missouri|WMT KMSX Western Montana|WOH KILN Western Ohio|WSD KUDX Western South Dakota|" +
    "WTN KNQA Western Tennessee|WWV KRLX West Virginia|WY KRIW Wyoming|EALAK PAKC Alaska Peninsula|NSEAK PAIH Gulf of Alaska coast|" +
    "SCAK PAHG South central Alaska|SEAK PACG Southeast Alaska|SINAK PAPD Interior Alaska|SWAK PABC Southwest Alaska|WFNAK PAEC Western Alaska|" +
    "HIKO PHKI Kauai and Oahu|HIMMH PHMO Oahu, Molokai and Maui|HIMH PHKM Hawaii Island and Maui|PR TJUA Puerto Rico|GUAM PGUA Guam"
