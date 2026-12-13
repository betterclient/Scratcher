import cast;
import looks;
import except::getStackTrace;
import array::*;

on GreenFlag {
    bool[] meow = arrayOf(5, (int index) -> false);

    meow(meow);
}

void meow(bool[] arr) {
    looks::say("${cast::toInt("aaaa")}");
}