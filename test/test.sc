import cast;
import looks;
import except::getStackTrace;
import array::*;
import sensing::ask;

on GreenFlag {
    int a = 0;
    looks::say("0 < x <= 360: ${ a < cast::toInt(ask("number?")) <= 360 }");
}