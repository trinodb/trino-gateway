/* Additional JS hackery */

// Release notes of older releases moved to separate pages. The main page keeps
// their anchors on links to the new location, and this follows such a link.
function followMovedAnchor() {
  const target = document.getElementById(decodeURIComponent(location.hash.slice(1)));
  if (target && target.matches("a.moved[href]")) {
    location.replace(target.href);
  }
}

// document$ is the page load observable of Material for MkDocs, which also
// emits for instant navigation
document$.subscribe(followMovedAnchor);
window.addEventListener("hashchange", followMovedAnchor);
